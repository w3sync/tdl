package daemon

import (
	"context"
	"encoding/json"
	"fmt"
	"math"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/go-faster/errors"
	"github.com/google/uuid"
	"github.com/gotd/contrib/middleware/ratelimit"
	"github.com/gotd/td/telegram"
	"github.com/gotd/td/telegram/auth"
	"github.com/gotd/td/telegram/auth/qrlogin"
	"github.com/gotd/td/tg"
	"github.com/gotd/td/tgerr"
	"go.uber.org/zap"
	"golang.org/x/time/rate"

	"github.com/iyear/tdl/app/chat"
	"github.com/iyear/tdl/core/logctx"
	"github.com/iyear/tdl/core/storage"
	tclientcore "github.com/iyear/tdl/core/tclient"
	"github.com/iyear/tdl/pkg/consts"
	"github.com/iyear/tdl/pkg/key"
	"github.com/iyear/tdl/pkg/kv"
	"github.com/iyear/tdl/pkg/tclient"
)

type activeRun struct {
	cancel          context.CancelFunc
	pauseRequested  bool
	cancelRequested bool
}

type itemProgress struct {
	downloaded int64
	total      int64
}

type authSession struct {
	mu       sync.Mutex
	id       string
	mode     string // "code" or "qr"
	state    string // "starting", "need_code", "waiting_scan", "need_password", "done", "error"
	qrURL    string
	errMsg   string
	user     *UserInfo
	codeCh   chan string
	passCh   chan string
	cancel   context.CancelFunc
}

type Manager struct {
	ctx     context.Context
	kvEng   kv.Storage
	logger  *zap.Logger
	engines *EngineRegistry

	mu       sync.RWMutex
	settings Settings
	jobs     map[string]*DownloadJob
	runs     map[string]*activeRun
	exports  map[string]*ExportJob
	auths    map[string]*authSession
	chats    []*chat.Dialog
}

func NewManager(ctx context.Context, kvEng kv.Storage, logger *zap.Logger) *Manager {
	m := &Manager{
		ctx:      ctx,
		kvEng:    kvEng,
		logger:   logger,
		engines:  NewEngineRegistry(),
		settings: DefaultSettings(),
		jobs:     make(map[string]*DownloadJob),
		runs:     make(map[string]*activeRun),
		exports:  make(map[string]*ExportJob),
		auths:    make(map[string]*authSession),
	}
	m.loadSettings()
	m.loadJobs()
	return m
}

func (m *Manager) settingsPath() string {
	return filepath.Join(consts.DataDir, "daemon_settings.json")
}

func (m *Manager) jobsPath() string {
	return filepath.Join(consts.DataDir, "daemon_jobs.json")
}

func (m *Manager) loadSettings() {
	b, err := os.ReadFile(m.settingsPath())
	if err != nil {
		return
	}
	var s Settings
	if err := json.Unmarshal(b, &s); err == nil {
		if s.Namespace == "" {
			s.Namespace = "default"
		}
		if s.Dir == "" {
			s.Dir = DefaultSettings().Dir
		}
		if s.Threads <= 0 {
			s.Threads = 4
		}
		if s.Limit <= 0 {
			s.Limit = 2
		}
		if s.Template == "" {
			s.Template = DefaultSettings().Template
		}
		if s.Engine == "" {
			s.Engine = "auto"
		}
		if s.MaxRetries < 0 {
			s.MaxRetries = 3
		}
		m.settings = s
	}
}

func (m *Manager) saveSettingsLocked() {
	b, err := json.MarshalIndent(m.settings, "", "  ")
	if err != nil {
		return
	}
	_ = os.WriteFile(m.settingsPath(), b, 0o644)
}

func (m *Manager) loadJobs() {
	b, err := os.ReadFile(m.jobsPath())
	if err != nil {
		return
	}
	var list []*DownloadJob
	if err := json.Unmarshal(b, &list); err != nil {
		return
	}
	for _, j := range list {
		if j.Status == StatusDownloading || j.Status == StatusQueued {
			j.Status = StatusPaused
			j.SpeedBps = 0
		}
		m.jobs[j.ID] = j
	}
}

func (m *Manager) saveJobsLocked() {
	list := make([]*DownloadJob, 0, len(m.jobs))
	for _, j := range m.jobs {
		list = append(list, j)
	}
	b, err := json.MarshalIndent(list, "", "  ")
	if err != nil {
		return
	}
	_ = os.WriteFile(m.jobsPath(), b, 0o644)
}

func (m *Manager) GetSettings() Settings {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return m.settings
}

func (m *Manager) UpdateSettings(s Settings) Settings {
	m.mu.Lock()
	defer m.mu.Unlock()
	if s.Namespace == "" {
		s.Namespace = "default"
	}
	if s.Dir == "" {
		s.Dir = m.settings.Dir
	}
	if s.Threads <= 0 {
		s.Threads = 4
	}
	if s.Limit <= 0 {
		s.Limit = 2
	}
	if s.PoolSize < 0 {
		s.PoolSize = 8
	}
	if s.Template == "" {
		s.Template = DefaultSettings().Template
	}
	m.settings = s
	m.saveSettingsLocked()
	return m.settings
}

func (m *Manager) Namespaces() ([]string, error) {
	return m.kvEng.Namespaces()
}

func (m *Manager) openKV(ns string) (storage.Storage, error) {
	if ns == "" {
		ns = m.GetSettings().Namespace
	}
	return m.kvEng.Open(ns)
}

func (m *Manager) runWithAuth(ctx context.Context, ns string, fn func(ctx context.Context, c *telegram.Client, kvd storage.Storage) error, middlewares ...telegram.Middleware) error {
	s := m.GetSettings()
	if ns == "" {
		ns = s.Namespace
	}
	kvd, err := m.openKV(ns)
	if err != nil {
		return errors.Wrap(err, "open kv storage")
	}
	client, err := tclient.New(ctx, tclient.Options{
		KV:               kvd,
		Proxy:            s.Proxy,
		ReconnectTimeout: 5 * time.Minute,
	}, false, middlewares...)
	if err != nil {
		return errors.Wrap(err, "create client")
	}
	return tclientcore.RunWithAuth(ctx, client, func(ctx context.Context) error {
		return fn(ctx, client, kvd)
	})
}

func (m *Manager) AuthStatus(ctx context.Context, ns string) AuthStatus {
	s := m.GetSettings()
	if ns == "" {
		ns = s.Namespace
	}
	var status AuthStatus
	status.Namespace = ns

	checkCtx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()

	err := m.runWithAuth(checkCtx, ns, func(ctx context.Context, c *telegram.Client, _ storage.Storage) error {
		u, err := c.Self(ctx)
		if err != nil {
			return err
		}
		status.LoggedIn = true
		status.User = &UserInfo{
			ID:        u.ID,
			Username:  u.Username,
			FirstName: u.FirstName,
			LastName:  u.LastName,
			Phone:     u.Phone,
		}
		return nil
	})
	if err != nil {
		status.LoggedIn = false
		status.Error = err.Error()
	}
	return status
}

func (m *Manager) Logout(ctx context.Context, ns string) error {
	if ns == "" {
		ns = m.GetSettings().Namespace
	}
	kvd, err := m.openKV(ns)
	if err != nil {
		return err
	}
	return kvd.Delete(ctx, "session")
}

// --- Phone + Code Auth ---

type channelAuth struct {
	phone string
	sess  *authSession
}

func (a channelAuth) Phone(_ context.Context) (string, error) {
	return a.phone, nil
}

func (a channelAuth) Code(ctx context.Context, _ *tg.AuthSentCode) (string, error) {
	a.sess.mu.Lock()
	a.sess.state = "need_code"
	a.sess.mu.Unlock()
	select {
	case c := <-a.sess.codeCh:
		return strings.TrimSpace(c), nil
	case <-ctx.Done():
		return "", ctx.Err()
	}
}

func (a channelAuth) Password(ctx context.Context) (string, error) {
	a.sess.mu.Lock()
	a.sess.state = "need_password"
	a.sess.mu.Unlock()
	select {
	case p := <-a.sess.passCh:
		return strings.TrimSpace(p), nil
	case <-ctx.Done():
		return "", ctx.Err()
	}
}

func (a channelAuth) SignUp(_ context.Context) (auth.UserInfo, error) {
	return auth.UserInfo{}, errors.New("sign up not supported")
}

func (a channelAuth) AcceptTermsOfService(_ context.Context, tos tg.HelpTermsOfService) error {
	return &auth.SignUpRequired{TermsOfService: tos}
}

func (m *Manager) StartCodeAuth(phone, ns string) (string, error) {
	s := m.GetSettings()
	if ns == "" {
		ns = s.Namespace
	}
	kvd, err := m.openKV(ns)
	if err != nil {
		return "", err
	}
	if err := kvd.Set(m.ctx, key.App(), []byte(tclient.AppDesktop)); err != nil {
		return "", err
	}

	c, err := tclient.New(m.ctx, tclient.Options{
		KV:               kvd,
		Proxy:            s.Proxy,
		ReconnectTimeout: 5 * time.Minute,
	}, true)
	if err != nil {
		return "", err
	}

	authCtx, cancel := context.WithTimeout(m.ctx, 5*time.Minute)
	sess := &authSession{
		id:     uuid.NewString(),
		mode:   "code",
		state:  "starting",
		codeCh: make(chan string, 1),
		passCh: make(chan string, 1),
		cancel: cancel,
	}

	m.mu.Lock()
	m.auths[sess.id] = sess
	m.mu.Unlock()

	go func() {
		defer cancel()
		err := c.Run(authCtx, func(ctx context.Context) error {
			if err := c.Ping(ctx); err != nil {
				return err
			}
			flow := auth.NewFlow(channelAuth{phone: strings.TrimSpace(phone), sess: sess}, auth.SendCodeOptions{})
			if err := c.Auth().IfNecessary(ctx, flow); err != nil {
				return err
			}
			u, err := c.Self(ctx)
			if err != nil {
				return err
			}
			sess.mu.Lock()
			sess.state = "done"
			sess.user = &UserInfo{
				ID:        u.ID,
				Username:  u.Username,
				FirstName: u.FirstName,
				LastName:  u.LastName,
				Phone:     u.Phone,
			}
			sess.mu.Unlock()
			return nil
		})
		if err != nil {
			sess.mu.Lock()
			if sess.state != "done" {
				sess.state = "error"
				sess.errMsg = err.Error()
			}
			sess.mu.Unlock()
		}
	}()

	return sess.id, nil
}

func (m *Manager) GetAuthSession(id string) (map[string]any, bool) {
	m.mu.RLock()
	sess, ok := m.auths[id]
	m.mu.RUnlock()
	if !ok {
		return nil, false
	}
	sess.mu.Lock()
	defer sess.mu.Unlock()
	return map[string]any{
		"sessionId": sess.id,
		"mode":      sess.mode,
		"state":     sess.state,
		"qrUrl":     sess.qrURL,
		"user":      sess.user,
		"error":     sess.errMsg,
	}, true
}

func (m *Manager) SubmitCode(id, code string) error {
	m.mu.RLock()
	sess, ok := m.auths[id]
	m.mu.RUnlock()
	if !ok {
		return fmt.Errorf("auth session not found")
	}
	select {
	case sess.codeCh <- code:
		return nil
	default:
		return fmt.Errorf("code channel full or not ready")
	}
}

func (m *Manager) SubmitPassword(id, password string) error {
	m.mu.RLock()
	sess, ok := m.auths[id]
	m.mu.RUnlock()
	if !ok {
		return fmt.Errorf("auth session not found")
	}
	select {
	case sess.passCh <- password:
		return nil
	default:
		return fmt.Errorf("password channel full or not ready")
	}
}

func (m *Manager) StartQRAuth(ns string) (string, error) {
	s := m.GetSettings()
	if ns == "" {
		ns = s.Namespace
	}
	kvd, err := m.openKV(ns)
	if err != nil {
		return "", err
	}
	if err := kvd.Set(m.ctx, key.App(), []byte(tclient.AppDesktop)); err != nil {
		return "", err
	}

	d := tg.NewUpdateDispatcher()
	c, err := tclient.New(m.ctx, tclient.Options{
		KV:               kvd,
		Proxy:            s.Proxy,
		ReconnectTimeout: 5 * time.Minute,
		UpdateHandler:    d,
	}, true)
	if err != nil {
		return "", err
	}

	authCtx, cancel := context.WithTimeout(m.ctx, 5*time.Minute)
	sess := &authSession{
		id:     uuid.NewString(),
		mode:   "qr",
		state:  "starting",
		passCh: make(chan string, 1),
		cancel: cancel,
	}

	m.mu.Lock()
	m.auths[sess.id] = sess
	m.mu.Unlock()

	go func() {
		defer cancel()
		err := c.Run(authCtx, func(ctx context.Context) error {
			_, err := c.QR().Auth(ctx, qrlogin.OnLoginToken(d), func(ctx context.Context, token qrlogin.Token) error {
				sess.mu.Lock()
				sess.qrURL = token.URL()
				sess.state = "waiting_scan"
				sess.mu.Unlock()
				return nil
			})
			if err != nil {
				if !tgerr.Is(err, "SESSION_PASSWORD_NEEDED") {
					return err
				}
				sess.mu.Lock()
				sess.state = "need_password"
				sess.mu.Unlock()
				select {
				case pwd := <-sess.passCh:
					if _, err := c.Auth().Password(ctx, strings.TrimSpace(pwd)); err != nil {
						return err
					}
				case <-ctx.Done():
					return ctx.Err()
				}
			}
			u, err := c.Self(ctx)
			if err != nil {
				return err
			}
			sess.mu.Lock()
			sess.state = "done"
			sess.user = &UserInfo{
				ID:        u.ID,
				Username:  u.Username,
				FirstName: u.FirstName,
				LastName:  u.LastName,
				Phone:     u.Phone,
			}
			sess.mu.Unlock()
			return nil
		})
		if err != nil {
			sess.mu.Lock()
			if sess.state != "done" {
				sess.state = "error"
				sess.errMsg = err.Error()
			}
			sess.mu.Unlock()
		}
	}()

	return sess.id, nil
}

// --- Chats & Export ---

func (m *Manager) ListChats(ctx context.Context, refresh bool) ([]*chat.Dialog, error) {
	if !refresh {
		m.mu.RLock()
		cached := m.chats
		m.mu.RUnlock()
		if len(cached) > 0 {
			return cached, nil
		}
	}

	limiter := ratelimit.New(rate.Every(500*time.Millisecond), 2)
	var dialogs []*chat.Dialog
	err := m.runWithAuth(ctx, "", func(ctx context.Context, c *telegram.Client, kvd storage.Storage) error {
		var err error
		dialogs, err = chat.ListDialogs(logctx.With(ctx, m.logger.Named("ls")), c, kvd, "true")
		return err
	}, limiter)
	if err != nil {
		return nil, err
	}

	m.mu.Lock()
	m.chats = dialogs
	m.mu.Unlock()
	return dialogs, nil
}

func (m *Manager) StartExport(req ExportRequest) (*ExportJob, error) {
	s := m.GetSettings()
	exportType := chat.ExportTypeId
	switch strings.ToLower(req.Type) {
	case "last":
		exportType = chat.ExportTypeLast
	case "time":
		exportType = chat.ExportTypeTime
	default:
		exportType = chat.ExportTypeId
	}

	input := append([]int(nil), req.Input...)
	switch exportType {
	case chat.ExportTypeId, chat.ExportTypeTime:
		switch len(input) {
		case 0:
			input = []int{0, math.MaxInt}
		case 1:
			input = append(input, math.MaxInt)
		}
		if len(input) != 2 {
			return nil, fmt.Errorf("input should have 1 or 2 integers for type %s", exportType)
		}
		if input[0] > input[1] {
			input[0], input[1] = input[1], input[0]
		}
	case chat.ExportTypeLast:
		if len(input) != 1 {
			return nil, fmt.Errorf("input should have 1 integer for type last")
		}
	}

	outPath := strings.TrimSpace(req.Output)
	if outPath == "" {
		outPath = filepath.Join(s.Dir, fmt.Sprintf("tdl-export-%d.json", time.Now().Unix()))
	} else if !filepath.IsAbs(outPath) {
		outPath = filepath.Join(s.Dir, outPath)
	}
	if err := os.MkdirAll(filepath.Dir(outPath), 0o755); err != nil {
		return nil, err
	}

	filter := strings.TrimSpace(req.Filter)
	if filter == "" {
		filter = "true"
	}

	now := time.Now()
	job := &ExportJob{
		ID:          uuid.NewString(),
		Chat:        req.Chat,
		Type:        exportType.String(),
		Input:       input,
		Thread:      req.Thread,
		Filter:      filter,
		Output:      outPath,
		WithContent: req.WithContent,
		All:         req.All,
		Raw:         req.Raw,
		Status:      "running",
		CreatedAt:   now,
		UpdatedAt:   now,
	}

	m.mu.Lock()
	m.exports[job.ID] = job
	m.mu.Unlock()

	go func() {
		limiter := ratelimit.New(rate.Every(500*time.Millisecond), 2)
		err := m.runWithAuth(m.ctx, "", func(ctx context.Context, c *telegram.Client, kvd storage.Storage) error {
			return chat.Export(logctx.With(ctx, m.logger.Named("export")), c, kvd, chat.ExportOptions{
				Type:        exportType,
				Chat:        job.Chat,
				Thread:      job.Thread,
				Input:       job.Input,
				Output:      job.Output,
				Filter:      job.Filter,
				WithContent: job.WithContent,
				All:         job.All,
				Raw:         job.Raw,
			})
		}, limiter)

		m.mu.Lock()
		job.UpdatedAt = time.Now()
		if err != nil {
			job.Status = "failed"
			job.Error = err.Error()
		} else {
			job.Status = "completed"
		}
		m.mu.Unlock()
	}()

	return job, nil
}

func (m *Manager) GetExport(id string) (*ExportJob, bool) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	j, ok := m.exports[id]
	return j, ok
}

// --- Download Manager ---

func (m *Manager) ListDownloads() []*DownloadJob {
	m.mu.RLock()
	defer m.mu.RUnlock()
	list := make([]*DownloadJob, 0, len(m.jobs))
	for _, j := range m.jobs {
		cp := *j
		list = append(list, &cp)
	}
	sort.Slice(list, func(i, j int) bool {
		return list[i].CreatedAt.After(list[j].CreatedAt)
	})
	return list
}

func (m *Manager) StartDownload(req DownloadRequest) (*DownloadJob, error) {
	if len(req.URLs) == 0 && len(req.Files) == 0 {
		return nil, fmt.Errorf("urls or files required")
	}

	s := m.GetSettings()
	dir := strings.TrimSpace(req.Dir)
	if dir == "" {
		dir = s.Dir
	}
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return nil, errors.Wrap(err, "create download dir")
	}

	title := strings.TrimSpace(req.Title)
	if title == "" {
		if len(req.URLs) > 0 {
			title = req.URLs[0]
			if len(req.URLs) > 1 {
				title = fmt.Sprintf("%s (+%d)", title, len(req.URLs)-1)
			}
		} else {
			title = filepath.Base(req.Files[0])
		}
	}

	boolOr := func(p *bool, def bool) bool {
		if p != nil {
			return *p
		}
		return def
	}
	intOr := func(v, def int) int {
		if v > 0 {
			return v
		}
		return def
	}
	tmpl := req.Template
	if tmpl == "" {
		tmpl = s.Template
	}

	initialStatus := StatusDownloading
	if req.StartPaused {
		initialStatus = StatusPaused
	}

	now := time.Now()
	job := &DownloadJob{
		ID:         uuid.NewString(),
		Title:      title,
		URLs:       req.URLs,
		Files:      req.Files,
		Dir:        dir,
		Include:    req.Include,
		Exclude:    req.Exclude,
		RewriteExt: boolOr(req.RewriteExt, s.RewriteExt),
		SkipSame:   boolOr(req.SkipSame, s.SkipSame),
		Group:      boolOr(req.Group, s.Group),
		Takeout:    boolOr(req.Takeout, s.Takeout),
		Desc:       boolOr(req.Desc, s.Desc),
		Threads:    intOr(req.Threads, s.Threads),
		Limit:      intOr(req.Limit, s.Limit),
		PoolSize:   intOr(req.PoolSize, s.PoolSize),
		DelayMs:    intOr(req.DelayMs, s.DelayMs),
		Template:   tmpl,
		Engine:     req.Engine,
		Status:     initialStatus,
		CreatedAt:  now,
		UpdatedAt:  now,
	}
	if job.Engine == "" {
		job.Engine = s.Engine
	}
	selectedEngine := m.engines.Select(job.Engine, job)
	job.Engine = selectedEngine.ID()

	m.mu.Lock()
	m.jobs[job.ID] = job
	m.saveJobsLocked()
	m.mu.Unlock()

	if !req.StartPaused {
		m.launchJob(job, false)
	}
	return job, nil
}

func (m *Manager) PauseDownload(id string) (*DownloadJob, error) {
	m.mu.Lock()
	job, ok := m.jobs[id]
	if !ok {
		m.mu.Unlock()
		return nil, fmt.Errorf("job not found")
	}
	run, running := m.runs[id]
	if running {
		run.pauseRequested = true
		run.cancel()
	} else if job.Status == StatusDownloading || job.Status == StatusQueued {
		job.Status = StatusPaused
		job.SpeedBps = 0
		job.UpdatedAt = time.Now()
		m.saveJobsLocked()
	}
	cp := *job
	m.mu.Unlock()
	return &cp, nil
}

func (m *Manager) ResumeDownload(id string) (*DownloadJob, error) {
	m.mu.Lock()
	job, ok := m.jobs[id]
	if !ok {
		m.mu.Unlock()
		return nil, fmt.Errorf("job not found")
	}
	if _, running := m.runs[id]; running {
		cp := *job
		m.mu.Unlock()
		return &cp, nil
	}
	job.Status = StatusDownloading
	job.Error = ""
	job.SpeedBps = 0
	job.UpdatedAt = time.Now()
	m.saveJobsLocked()
	m.mu.Unlock()

	m.launchJob(job, true)
	return job, nil
}

func (m *Manager) CancelDownload(id string) (*DownloadJob, error) {
	m.mu.Lock()
	job, ok := m.jobs[id]
	if !ok {
		m.mu.Unlock()
		return nil, fmt.Errorf("job not found")
	}
	if run, running := m.runs[id]; running {
		run.cancelRequested = true
		run.cancel()
	} else {
		job.Status = StatusCanceled
		job.SpeedBps = 0
		job.UpdatedAt = time.Now()
		m.saveJobsLocked()
	}
	cp := *job
	m.mu.Unlock()
	return &cp, nil
}

func (m *Manager) DeleteDownload(id string) error {
	m.mu.Lock()
	if run, running := m.runs[id]; running {
		run.cancelRequested = true
		run.cancel()
	}
	delete(m.jobs, id)
	m.saveJobsLocked()
	m.mu.Unlock()
	return nil
}

type jobObserver struct {
	mgr       *Manager
	job       *DownloadJob
	mu        sync.Mutex
	items     map[int]*itemProgress
	lastTick  time.Time
	lastBytes int64
}

func (o *jobObserver) OnTotal(total int) {
	o.mgr.mu.Lock()
	o.job.TotalItems = total
	o.job.UpdatedAt = time.Now()
	o.mgr.mu.Unlock()
}

func (o *jobObserver) OnAdd(id int, name string, size int64) {
	o.mu.Lock()
	o.items[id] = &itemProgress{total: size}
	o.mu.Unlock()

	o.mgr.mu.Lock()
	o.job.CurrentFile = name
	o.recomputeLocked()
	o.mgr.mu.Unlock()
}

func (o *jobObserver) OnProgress(id int, downloaded, total int64) {
	o.mu.Lock()
	it, ok := o.items[id]
	if !ok {
		it = &itemProgress{}
		o.items[id] = it
	}
	it.downloaded = downloaded
	it.total = total
	o.mu.Unlock()

	o.mgr.mu.Lock()
	o.recomputeLocked()
	o.mgr.mu.Unlock()
}

func (o *jobObserver) OnDone(id int, name string, err error) {
	o.mu.Lock()
	if it, ok := o.items[id]; ok && err == nil {
		it.downloaded = it.total
	}
	o.mu.Unlock()

	o.mgr.mu.Lock()
	if err == nil {
		o.job.CompletedItems++
	}
	o.recomputeLocked()
	o.mgr.mu.Unlock()
}

func (o *jobObserver) recomputeLocked() {
	o.mu.Lock()
	var dlSum, totalSum int64
	for _, it := range o.items {
		dlSum += it.downloaded
		totalSum += it.total
	}
	o.mu.Unlock()

	now := time.Now()
	if o.lastTick.IsZero() {
		o.lastTick = now
		o.lastBytes = dlSum
	} else if dt := now.Sub(o.lastTick).Seconds(); dt >= 0.5 {
		delta := dlSum - o.lastBytes
		if delta >= 0 {
			o.job.SpeedBps = int64(float64(delta) / dt)
		}
		o.lastTick = now
		o.lastBytes = dlSum
	}

	o.job.DownloadedBytes = dlSum
	o.job.TotalBytes = totalSum
	o.job.UpdatedAt = now
}

func (m *Manager) ListEngines() []EngineInfo {
	return m.engines.List()
}

func (m *Manager) ReadLogs(maxLines int) []string {
	if maxLines <= 0 {
		maxLines = 200
	}
	logFile := filepath.Join(consts.LogPath, "latest.log")
	b, err := os.ReadFile(logFile)
	if err != nil {
		return []string{}
	}
	raw := strings.Split(strings.TrimRight(string(b), "\r\n"), "\n")
	if len(raw) > maxLines {
		raw = raw[len(raw)-maxLines:]
	}
	return raw
}

func (m *Manager) ClearLogs() error {
	logFile := filepath.Join(consts.LogPath, "latest.log")
	return os.WriteFile(logFile, []byte{}, 0o644)
}

func (m *Manager) PreviewJSON(path string) (*JsonPreviewResponse, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, errors.Wrap(err, "read json file")
	}
	var tdlDoc struct {
		ID       int64          `json:"id"`
		Messages []JsonFileItem `json:"messages"`
	}
	if err := json.Unmarshal(b, &tdlDoc); err != nil {
		return nil, errors.Wrap(err, "parse json file")
	}
	return &JsonPreviewResponse{
		Path:   path,
		ChatID: tdlDoc.ID,
		Count:  len(tdlDoc.Messages),
		Items:  tdlDoc.Messages,
	}, nil
}

func isTransientNetErr(err error) bool {
	if err == nil {
		return false
	}
	msg := strings.ToLower(err.Error())
	return strings.Contains(msg, "network is unreachable") ||
		strings.Contains(msg, "connection reset") ||
		strings.Contains(msg, "broken pipe") ||
		strings.Contains(msg, "timeout") ||
		strings.Contains(msg, "eof")
}

func (m *Manager) launchJob(job *DownloadJob, cont bool) {
	jobCtx, cancel := context.WithCancel(m.ctx)
	run := &activeRun{cancel: cancel}
	engine := m.engines.Select(job.Engine, job)

	m.mu.Lock()
	job.Engine = engine.ID()
	m.runs[job.ID] = run
	m.mu.Unlock()

	obs := &jobObserver{
		mgr:   m,
		job:   job,
		items: make(map[int]*itemProgress),
	}

	maxRetries := m.GetSettings().MaxRetries
	if maxRetries < 0 {
		maxRetries = 0
	}

	go func() {
		defer cancel()
		var err error
		for attempt := 0; attempt <= maxRetries; attempt++ {
			err = engine.Run(jobCtx, m, job, cont || attempt > 0, obs)
			if err == nil || run.pauseRequested || run.cancelRequested || errors.Is(err, context.Canceled) {
				break
			}
			if !isTransientNetErr(err) || attempt == maxRetries {
				break
			}
			m.logger.Warn("Transient download error, retrying",
				zap.String("jobId", job.ID),
				zap.Int("attempt", attempt+1),
				zap.Error(err))
			select {
			case <-time.After(time.Duration(attempt+1) * 2 * time.Second):
			case <-jobCtx.Done():
				err = jobCtx.Err()
			}
			if errors.Is(err, context.Canceled) {
				break
			}
		}

		m.mu.Lock()
		delete(m.runs, job.ID)
		job.SpeedBps = 0
		job.UpdatedAt = time.Now()
		switch {
		case run.pauseRequested:
			job.Status = StatusPaused
		case run.cancelRequested:
			job.Status = StatusCanceled
		case err != nil:
			if errors.Is(err, context.Canceled) {
				job.Status = StatusPaused
			} else {
				job.Status = StatusFailed
				job.Error = err.Error()
			}
		default:
			job.Status = StatusCompleted
		}
		m.saveJobsLocked()
		m.mu.Unlock()
	}()
}
