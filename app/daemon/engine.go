package daemon

import (
	"bufio"
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gotd/td/telegram"

	"github.com/iyear/tdl/app/dl"
	"github.com/iyear/tdl/core/logctx"
	"github.com/iyear/tdl/core/storage"
	"github.com/iyear/tdl/pkg/consts"
)

// DownloadEngine is an extensible backend interface for executing download jobs.
// Register additional backends (e.g., yt-dlp, curl, gallery-dl) on EngineRegistry.
type DownloadEngine interface {
	ID() string
	Name() string
	Description() string
	ResolveBinary() (string, string, bool) // path, version, available
	CanHandle(job *DownloadJob) bool
	Run(ctx context.Context, mgr *Manager, job *DownloadJob, cont bool, obs dl.ProgressObserver) error
}

type EngineRegistry struct {
	mu      sync.RWMutex
	order   []string
	engines map[string]DownloadEngine
}

func NewEngineRegistry() *EngineRegistry {
	r := &EngineRegistry{
		engines: make(map[string]DownloadEngine),
	}
	r.Register(&tdlEngine{})
	r.Register(&aria2Engine{})
	return r
}

func (r *EngineRegistry) Register(e DownloadEngine) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, exists := r.engines[e.ID()]; !exists {
		r.order = append(r.order, e.ID())
	}
	r.engines[e.ID()] = e
}

func (r *EngineRegistry) Select(preferred string, job *DownloadJob) DownloadEngine {
	r.mu.RLock()
	defer r.mu.RUnlock()

	pref := strings.ToLower(strings.TrimSpace(preferred))
	if pref != "" && pref != "auto" {
		if e, ok := r.engines[pref]; ok {
			if _, _, avail := e.ResolveBinary(); avail && e.CanHandle(job) {
				return e
			}
		}
	}

	// Auto-select: prefer aria2c for direct HTTP/FTP/magnet URLs when available
	if aria, ok := r.engines["aria2c"]; ok {
		if _, _, avail := aria.ResolveBinary(); avail && aria.CanHandle(job) {
			return aria
		}
	}
	return r.engines["tdl"]
}

func (r *EngineRegistry) List() []EngineInfo {
	r.mu.RLock()
	defer r.mu.RUnlock()

	out := make([]EngineInfo, 0, len(r.order)+2)
	for _, id := range r.order {
		e := r.engines[id]
		path, ver, avail := e.ResolveBinary()
		out = append(out, EngineInfo{
			ID:          e.ID(),
			Name:        e.Name(),
			Description: e.Description(),
			Available:   avail,
			Path:        path,
			Version:     ver,
		})
	}

	// Also report optional companion helper binaries
	for _, helper := range []struct {
		id, name, desc string
	}{
		{"yt-dlp", "yt-dlp", "Video/audio extractor for web media sites"},
		{"ffmpeg", "FFmpeg", "Media muxer/remuxer for split video & audio streams"},
	} {
		path, ver, avail := lookupBinary(helper.id)
		out = append(out, EngineInfo{
			ID:          helper.id,
			Name:        helper.name,
			Description: helper.desc,
			Available:   avail,
			Path:        path,
			Version:     ver,
		})
	}
	return out
}

func lookupBinary(name string) (string, string, bool) {
	candidates := []string{
		filepath.Join(consts.HomeDir, "bin", name),
		filepath.Join(consts.DataDir, "bin", name),
	}
	if binDir := os.Getenv("TDL_BIN_DIR"); binDir != "" {
		candidates = append([]string{filepath.Join(binDir, name)}, candidates...)
	}
	if p, err := exec.LookPath(name); err == nil {
		candidates = append([]string{p}, candidates...)
	}

	for _, c := range candidates {
		info, err := os.Stat(c)
		if err != nil || info.IsDir() {
			continue
		}
		ver := ""
		if out, err := exec.Command(c, "--version").Output(); err == nil {
			lines := strings.Split(strings.TrimSpace(string(out)), "\n")
			if len(lines) > 0 {
				ver = strings.TrimSpace(lines[0])
			}
		}
		return c, ver, true
	}
	return "", "", false
}

// --- Native TDL Engine ---

type tdlEngine struct{}

func (e *tdlEngine) ID() string          { return "tdl" }
func (e *tdlEngine) Name() string        { return "TDL (Native MTProto)" }
func (e *tdlEngine) Description() string { return "Built-in Telegram downloader with protected chat & DC pool support" }
func (e *tdlEngine) ResolveBinary() (string, string, bool) {
	exe, _ := os.Executable()
	return exe, consts.Version, true
}
func (e *tdlEngine) CanHandle(_ *DownloadJob) bool { return true }

func (e *tdlEngine) Run(ctx context.Context, mgr *Manager, job *DownloadJob, cont bool, obs dl.ProgressObserver) error {
	return mgr.runWithAuth(ctx, "", func(ctx context.Context, c *telegram.Client, kvd storage.Storage) error {
		return dl.Run(logctx.With(ctx, mgr.logger.Named("dl")), c, kvd, dl.Options{
			Dir:        job.Dir,
			RewriteExt: job.RewriteExt,
			SkipSame:   job.SkipSame,
			Template:   job.Template,
			URLs:       job.URLs,
			Files:      job.Files,
			Include:    job.Include,
			Exclude:    job.Exclude,
			Desc:       job.Desc,
			Takeout:    job.Takeout,
			Group:      job.Group,
			Continue:   cont,
			Threads:    job.Threads,
			Limit:      job.Limit,
			PoolSize:   job.PoolSize,
			Delay:      time.Duration(job.DelayMs) * time.Millisecond,
			Observer:   obs,
		})
	})
}

// --- aria2c Fast Multi-Connection Engine ---

type aria2Engine struct{}

func (e *aria2Engine) ID() string          { return "aria2c" }
func (e *aria2Engine) Name() string        { return "aria2c Accelerator" }
func (e *aria2Engine) Description() string { return "Multi-connection accelerator for HTTP/HTTPS/FTP & magnet links" }
func (e *aria2Engine) ResolveBinary() (string, string, bool) {
	return lookupBinary("aria2c")
}

func (e *aria2Engine) CanHandle(job *DownloadJob) bool {
	if len(job.Files) > 0 || len(job.URLs) == 0 {
		return false
	}
	for _, u := range job.URLs {
		lu := strings.ToLower(strings.TrimSpace(u))
		if strings.Contains(lu, "t.me/") || strings.Contains(lu, "telegram.me/") {
			return false
		}
		if strings.HasPrefix(lu, "http://") || strings.HasPrefix(lu, "https://") ||
			strings.HasPrefix(lu, "ftp://") || strings.HasPrefix(lu, "magnet:") {
			continue
		}
		return false
	}
	return true
}

var aria2ProgressRe = regexp.MustCompile(`([0-9.]+)([KMGT]?i?B)/([0-9.]+)([KMGT]?i?B)`)

func parseSizeToken(val, unit string) int64 {
	f, err := strconv.ParseFloat(val, 64)
	if err != nil {
		return 0
	}
	mult := float64(1)
	switch strings.ToUpper(unit) {
	case "KB", "KIB":
		mult = 1024
	case "MB", "MIB":
		mult = 1024 * 1024
	case "GB", "GIB":
		mult = 1024 * 1024 * 1024
	case "TB", "TIB":
		mult = 1024 * 1024 * 1024 * 1024
	}
	return int64(f * mult)
}

func (e *aria2Engine) Run(ctx context.Context, mgr *Manager, job *DownloadJob, _ bool, obs dl.ProgressObserver) error {
	bin, _, ok := e.ResolveBinary()
	if !ok {
		return fmt.Errorf("aria2c binary not installed")
	}

	s := mgr.GetSettings()
	threads := job.Threads
	if threads <= 0 {
		threads = 8
	}
	if threads > 16 {
		threads = 16
	}

	obs.OnTotal(len(job.URLs))

	for idx, u := range job.URLs {
		if err := ctx.Err(); err != nil {
			return err
		}
		obs.OnAdd(idx, u, 0)

		args := []string{
			"--dir=" + job.Dir,
			"--continue=true",
			"--auto-file-renaming=false",
			"--allow-overwrite=false",
			"--summary-interval=1",
			"--console-log-level=warn",
			fmt.Sprintf("--max-connection-per-server=%d", threads),
			fmt.Sprintf("--split=%d", threads),
			"--min-split-size=1M",
		}
		if s.Proxy != "" {
			args = append(args, "--all-proxy="+s.Proxy)
		}
		if strings.TrimSpace(s.Aria2Args) != "" {
			args = append(args, strings.Fields(s.Aria2Args)...)
		}
		args = append(args, u)

		cmd := exec.CommandContext(ctx, bin, args...)
		stdout, err := cmd.StdoutPipe()
		if err != nil {
			obs.OnDone(idx, u, err)
			return err
		}
		cmd.Stderr = cmd.Stdout

		if err := cmd.Start(); err != nil {
			obs.OnDone(idx, u, err)
			return err
		}

		scanner := bufio.NewScanner(stdout)
		for scanner.Scan() {
			line := scanner.Text()
			if m := aria2ProgressRe.FindStringSubmatch(line); len(m) == 5 {
				dlBytes := parseSizeToken(m[1], m[2])
				totBytes := parseSizeToken(m[3], m[4])
				obs.OnProgress(idx, dlBytes, totBytes)
			}
		}

		if err := cmd.Wait(); err != nil {
			obs.OnDone(idx, u, err)
			return err
		}
		obs.OnDone(idx, u, nil)
	}
	return nil
}
