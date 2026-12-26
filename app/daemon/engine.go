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
	"golang.org/x/sync/errgroup"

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

	// Auto-select: prefer aria2c for direct HTTP/FTP/magnet URLs when available;
	// use native tdl engine for Telegram links/JSON by default (user can explicitly choose aria2c to use tdl --serve + aria2c).
	if aria, ok := r.engines["aria2c"]; ok {
		if _, _, avail := aria.ResolveBinary(); avail && isDirectHTTPOrMagnetJob(job) {
			return aria
		}
	}
	return r.engines["tdl"]
}

func isDirectHTTPOrMagnetJob(job *DownloadJob) bool {
	if job == nil || len(job.Files) > 0 || len(job.URLs) == 0 {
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
// Supports BOTH direct HTTP/HTTPS/FTP/magnet URLs AND Telegram links/JSON files
// via tdl's own ephemeral localhost HTTP range-streaming server (dl.StartServe).

type aria2Engine struct{}

func (e *aria2Engine) ID() string   { return "aria2c" }
func (e *aria2Engine) Name() string { return "aria2c Accelerator" }
func (e *aria2Engine) Description() string {
	return "Multi-connection accelerator for HTTP/HTTPS/magnet & Telegram (via tdl range serve)"
}
func (e *aria2Engine) ResolveBinary() (string, string, bool) {
	return lookupBinary("aria2c")
}

// CanHandle returns true for direct URLs AND Telegram links/JSON (served via tdl --serve).
func (e *aria2Engine) CanHandle(job *DownloadJob) bool {
	return job != nil && (len(job.URLs) > 0 || len(job.Files) > 0)
}

var (
	aria2HumanRe = regexp.MustCompile(`([0-9.]+)([KMGT]?i?B)/([0-9.]+)([KMGT]?i?B)`)
	aria2RawRe   = regexp.MustCompile(`\s(\d+)B/(\d+)B`)
)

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

func parseAria2ProgressLine(line string) (downloaded, total int64, ok bool) {
	if m := aria2HumanRe.FindStringSubmatch(line); len(m) == 5 {
		dlBytes := parseSizeToken(m[1], m[2])
		totBytes := parseSizeToken(m[3], m[4])
		if totBytes > 0 {
			return dlBytes, totBytes, true
		}
	}
	if m := aria2RawRe.FindStringSubmatch(line); len(m) == 3 {
		dlBytes, err1 := strconv.ParseInt(m[1], 10, 64)
		totBytes, err2 := strconv.ParseInt(m[2], 10, 64)
		if err1 == nil && err2 == nil && totBytes > 0 {
			return dlBytes, totBytes, true
		}
	}
	return 0, 0, false
}

func buildAria2Args(dir string, threads int, proxy, extraArgs, outName, targetURL string, isLocalServe bool) []string {
	if threads <= 0 {
		threads = 8
	}
	if threads > 16 {
		threads = 16
	}

	args := []string{
		"--dir=" + dir,
		"--continue=true",
		"--file-allocation=none",
		"--auto-file-renaming=false",
		"--allow-overwrite=false",
		"--summary-interval=1",
		"--console-log-level=warn",
		"--max-tries=5",
		"--retry-wait=2",
		"--timeout=30",
		"--connect-timeout=15",
		fmt.Sprintf("--max-connection-per-server=%d", threads),
		fmt.Sprintf("--split=%d", threads),
		"--min-split-size=1M",
	}
	if outName != "" {
		args = append(args, "--out="+outName)
	} else {
		args = append(args, "--content-disposition-default-utf8=true")
	}
	// Never route localhost tdl --serve traffic through the user's external proxy!
	if !isLocalServe && strings.TrimSpace(proxy) != "" {
		args = append(args, "--all-proxy="+strings.TrimSpace(proxy))
	}
	if strings.TrimSpace(extraArgs) != "" {
		args = append(args, strings.Fields(extraArgs)...)
	}
	args = append(args, targetURL)
	return args
}

func runAria2Single(
	ctx context.Context,
	bin string,
	args []string,
	idx int,
	label string,
	obs dl.ProgressObserver,
) error {
	cmd := exec.CommandContext(ctx, bin, args...)
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = cmd.Stdout

	if err := cmd.Start(); err != nil {
		return err
	}

	scanner := bufio.NewScanner(stdout)
	for scanner.Scan() {
		if dlBytes, totBytes, ok := parseAria2ProgressLine(scanner.Text()); ok {
			obs.OnProgress(idx, dlBytes, totBytes)
		}
	}

	if err := cmd.Wait(); err != nil {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		return fmt.Errorf("aria2c failed for %s: %w", label, err)
	}
	return nil
}

func runAria2Batch(
	ctx context.Context,
	bin string,
	job *DownloadJob,
	settings Settings,
	urls []string,
	labels []string,
	isLocalServe bool,
	obs dl.ProgressObserver,
) error {
	if err := os.MkdirAll(job.Dir, 0o755); err != nil {
		return fmt.Errorf("create download dir: %w", err)
	}

	limit := job.Limit
	if limit <= 0 {
		limit = 2
	}
	if limit > 16 {
		limit = 16
	}

	obs.OnTotal(len(urls))

	wg, wgCtx := errgroup.WithContext(ctx)
	wg.SetLimit(limit)

	for i, u := range urls {
		idx := i
		targetURL := u
		label := u
		if i < len(labels) && labels[i] != "" {
			label = labels[i]
		}
		wg.Go(func() error {
			if err := wgCtx.Err(); err != nil {
				return err
			}
			obs.OnAdd(idx, label, 0)
			args := buildAria2Args(job.Dir, job.Threads, settings.Proxy, settings.Aria2Args, "", targetURL, isLocalServe)
			err := runAria2Single(wgCtx, bin, args, idx, label, obs)
			obs.OnDone(idx, label, err)
			return err
		})
	}

	return wg.Wait()
}

func (e *aria2Engine) Run(ctx context.Context, mgr *Manager, job *DownloadJob, _ bool, obs dl.ProgressObserver) error {
	bin, _, ok := e.ResolveBinary()
	if !ok {
		return fmt.Errorf("aria2c binary not installed")
	}
	s := mgr.GetSettings()

	// Case 1: Direct HTTP/HTTPS/FTP/magnet URLs
	if isDirectHTTPOrMagnetJob(job) {
		return runAria2Batch(ctx, bin, job, s, job.URLs, job.URLs, false, obs)
	}

	// Case 2: Telegram URLs or exported JSON files — spin up tdl's own ephemeral HTTP range server
	// and drive multi-connection parallel downloads with aria2c!
	return mgr.runWithAuth(ctx, "", func(ctx context.Context, c *telegram.Client, kvd storage.Storage) error {
		session, err := dl.StartServe(ctx, c, kvd, dl.Options{
			Dir:      job.Dir,
			URLs:     job.URLs,
			Files:    job.Files,
			Include:  job.Include,
			Exclude:  job.Exclude,
			Takeout:  job.Takeout,
			Group:    job.Group,
			PoolSize: job.PoolSize,
		})
		if err != nil {
			return err
		}
		defer func() { _ = session.Close() }()

		urls := make([]string, 0, len(session.Items))
		labels := make([]string, 0, len(session.Items))
		for _, item := range session.Items {
			urls = append(urls, item.URL)
			labels = append(labels, fmt.Sprintf("%d_%d", item.DialogID, item.MessageID))
		}
		if len(urls) == 0 {
			return fmt.Errorf("no downloadable Telegram messages found")
		}

		return runAria2Batch(ctx, bin, job, s, urls, labels, true, obs)
	})
}
