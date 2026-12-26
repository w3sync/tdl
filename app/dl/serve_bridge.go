package dl

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"strconv"
	"sync"
	"time"

	"github.com/go-faster/errors"
	"github.com/gorilla/mux"
	"github.com/gotd/contrib/http_io"
	"github.com/gotd/contrib/partio"
	"github.com/gotd/contrib/tg_io"
	"github.com/gotd/td/telegram"
	"github.com/gotd/td/telegram/peers"
	"github.com/spf13/viper"

	"github.com/iyear/tdl/core/dcpool"
	"github.com/iyear/tdl/core/downloader"
	"github.com/iyear/tdl/core/logctx"
	"github.com/iyear/tdl/core/storage"
	"github.com/iyear/tdl/core/tclient"
	"github.com/iyear/tdl/core/tmedia"
	"github.com/iyear/tdl/core/util/tutil"
	"github.com/iyear/tdl/pkg/consts"
	"github.com/iyear/tdl/pkg/tmessage"
)

// ServeItem represents one Telegram media message exposed over the local HTTP range server.
type ServeItem struct {
	DialogID  int64
	MessageID int
	URL       string
}

// ServeSession manages an ephemeral localhost HTTP range server for external engines (e.g., aria2c).
type ServeSession struct {
	BaseURL string
	Items   []ServeItem

	pool   dcpool.Pool
	server *http.Server
	cancel context.CancelFunc
}

func (s *ServeSession) Close() error {
	if s == nil {
		return nil
	}
	if s.cancel != nil {
		s.cancel()
	}
	if s.server != nil {
		shutCtx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		_ = s.server.Shutdown(shutCtx)
	}
	if s.pool != nil {
		return s.pool.Close()
	}
	return nil
}

// StartServe starts an ephemeral 127.0.0.1 range-capable HTTP server backed by tdl's DC pool
// so external multi-connection accelerators such as aria2c can download Telegram media directly.
func StartServe(ctx context.Context, c *telegram.Client, kvd storage.Storage, opts Options) (*ServeSession, error) {
	serveCtx, cancel := context.WithCancel(ctx)

	poolSize := opts.PoolSize
	if poolSize <= 0 {
		poolSize = viper.GetInt(consts.FlagPoolSize)
	}
	if poolSize <= 0 {
		poolSize = 8
	}

	pool := dcpool.NewPool(c,
		int64(poolSize),
		tclient.NewDefaultMiddlewares(serveCtx, viper.GetDuration(consts.FlagReconnectTimeout))...)

	parsers := []parser{
		{Data: opts.URLs, Parser: tmessage.FromURL(serveCtx, pool, kvd, opts.URLs)},
		{Data: opts.Files, Parser: tmessage.FromFile(serveCtx, pool, kvd, opts.Files, true)},
	}
	dialogs, err := collectDialogs(parsers)
	if err != nil {
		cancel()
		_ = pool.Close()
		return nil, err
	}

	manager := peers.Options{Storage: storage.NewPeers(kvd)}.Build(pool.Default(serveCtx))
	selector := mediaSelector{quality: opts.VideoQuality}
	cache := &sync.Map{}

	router := mux.NewRouter()
	router.Handle("/{peer}/{message:[0-9]+}", handler(func(w http.ResponseWriter, r *http.Request) error {
		vars := mux.Vars(r)
		peer := vars["peer"]
		messageStr := vars["message"]

		var item *media
		if t, ok := cache.Load(r.URL.Path); ok {
			item = t.(*media)
		} else {
			message, err := strconv.Atoi(messageStr)
			if err != nil {
				return errors.Wrap(err, "invalid message id")
			}
			p, err := tutil.GetInputPeer(serveCtx, manager, peer)
			if err != nil {
				return errors.Wrap(err, "resolve peer")
			}
			msg, err := tutil.GetSingleMessage(serveCtx, pool.Default(serveCtx), p.InputPeer(), message)
			if err != nil {
				return errors.Wrap(err, "resolve message")
			}
			primary, ok := tmedia.GetMedia(msg)
			if !ok {
				return errors.New("message has no downloadable media")
			}
			item = selector.selectMedia(msg.Media, primary)
			cache.Store(r.URL.Path, item)
		}

		api := pool.Client(serveCtx, item.DC)
		if opts.Takeout {
			api = pool.Takeout(serveCtx, item.DC)
		}

		u := partio.NewStreamer(
			tg_io.NewDownloader(api).ChunkSource(item.Size, item.InputFileLoc),
			int64(downloader.MaxPartSize))

		w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, item.Name))

		http_io.NewHandler(u, item.Size).
			WithContentType(item.mime).
			WithLog(logctx.From(serveCtx).Named("serve")).
			ServeHTTP(w, r)
		return nil
	}))

	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		cancel()
		_ = pool.Close()
		return nil, errors.Wrap(err, "listen ephemeral serve port")
	}

	baseURL := "http://" + ln.Addr().String()
	items := make([]ServeItem, 0)
	for _, group := range dialogs {
		for _, d := range group {
			peerID := tutil.GetInputPeerID(d.Peer)
			for _, m := range d.Messages {
				items = append(items, ServeItem{
					DialogID:  peerID,
					MessageID: m,
					URL:       fmt.Sprintf("%s/%d/%d", baseURL, peerID, m),
				})
			}
		}
	}

	srv := &http.Server{
		Handler:           router,
		ReadHeaderTimeout: 15 * time.Second,
	}

	go func() {
		_ = srv.Serve(ln)
	}()

	return &ServeSession{
		BaseURL: baseURL,
		Items:   items,
		pool:    pool,
		server:  srv,
		cancel:  cancel,
	}, nil
}
