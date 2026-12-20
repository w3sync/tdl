package daemon

import "time"

type JobStatus string

const (
	StatusQueued      JobStatus = "queued"
	StatusDownloading JobStatus = "downloading"
	StatusPaused      JobStatus = "paused"
	StatusCompleted   JobStatus = "completed"
	StatusFailed      JobStatus = "failed"
	StatusCanceled    JobStatus = "canceled"
)

type Settings struct {
	Namespace  string `json:"namespace"`
	Proxy      string `json:"proxy"`
	Dir        string `json:"dir"`
	Threads    int    `json:"threads"`
	Limit      int    `json:"limit"`
	PoolSize   int    `json:"poolSize"`
	DelayMs    int    `json:"delayMs"`
	Template   string `json:"template"`
	RewriteExt bool   `json:"rewriteExt"`
	SkipSame   bool   `json:"skipSame"`
	Group      bool   `json:"group"`
	Takeout    bool   `json:"takeout"`
	Desc       bool   `json:"desc"`
	Debug      bool   `json:"debug"`
	Engine     string `json:"engine"`     // "auto", "tdl", "aria2c"
	MaxRetries int    `json:"maxRetries"` // auto-retry count for transient network drops
	Aria2Args  string `json:"aria2Args"`  // optional extra flags for aria2c
}

func DefaultSettings() Settings {
	return Settings{
		Namespace:  "default",
		Dir:        "/storage/emulated/0/Download/tdl",
		Threads:    4,
		Limit:      2,
		PoolSize:   8,
		DelayMs:    0,
		Template:   `{{ .DialogID }}_{{ .MessageID }}_{{ filenamify .FileName }}`,
		Engine:     "auto",
		MaxRetries: 3,
	}
}

type DownloadRequest struct {
	Title      string   `json:"title"`
	URLs       []string `json:"urls"`
	Files      []string `json:"files"`
	Dir        string   `json:"dir"`
	Include    []string `json:"include"`
	Exclude    []string `json:"exclude"`
	RewriteExt *bool    `json:"rewriteExt,omitempty"`
	SkipSame   *bool    `json:"skipSame,omitempty"`
	Group      *bool    `json:"group,omitempty"`
	Takeout    *bool    `json:"takeout,omitempty"`
	Desc       *bool    `json:"desc,omitempty"`
	Threads    int      `json:"threads,omitempty"`
	Limit      int      `json:"limit,omitempty"`
	PoolSize   int      `json:"poolSize,omitempty"`
	DelayMs    int      `json:"delayMs,omitempty"`
	Template   string   `json:"template,omitempty"`
	Engine     string   `json:"engine,omitempty"`     // "auto", "tdl", "aria2c"
	StartPaused bool    `json:"startPaused,omitempty"`
}

type DownloadJob struct {
	ID              string    `json:"id"`
	Title           string    `json:"title"`
	URLs            []string  `json:"urls"`
	Files           []string  `json:"files"`
	Dir             string    `json:"dir"`
	Include         []string  `json:"include"`
	Exclude         []string  `json:"exclude"`
	RewriteExt      bool      `json:"rewriteExt"`
	SkipSame        bool      `json:"skipSame"`
	Group           bool      `json:"group"`
	Takeout         bool      `json:"takeout"`
	Desc            bool      `json:"desc"`
	Threads         int       `json:"threads"`
	Limit           int       `json:"limit"`
	PoolSize        int       `json:"poolSize"`
	DelayMs         int       `json:"delayMs"`
	Template        string    `json:"template"`
	Engine          string    `json:"engine"`
	Status          JobStatus `json:"status"`
	DownloadedBytes int64     `json:"downloadedBytes"`
	TotalBytes      int64     `json:"totalBytes"`
	SpeedBps        int64     `json:"speedBps"`
	CompletedItems  int       `json:"completedItems"`
	TotalItems      int       `json:"totalItems"`
	CurrentFile     string    `json:"currentFile"`
	Error           string    `json:"error,omitempty"`
	CreatedAt       time.Time `json:"createdAt"`
	UpdatedAt       time.Time `json:"updatedAt"`
}

type EngineInfo struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Description string `json:"description"`
	Available   bool   `json:"available"`
	Path        string `json:"path,omitempty"`
	Version     string `json:"version,omitempty"`
}

type JsonFileItem struct {
	ID   int    `json:"id"`
	Type string `json:"type"`
	File string `json:"file"`
	Date int    `json:"date,omitempty"`
	Text string `json:"text,omitempty"`
}

type JsonPreviewResponse struct {
	Path     string         `json:"path"`
	ChatID   int64          `json:"chatId,omitempty"`
	Count    int            `json:"count"`
	Items    []JsonFileItem `json:"items"`
}

type ExportRequest struct {
	Chat        string `json:"chat"`
	Type        string `json:"type"` // "id", "last", "time"
	Input       []int  `json:"input"`
	Thread      int    `json:"thread"`
	Filter      string `json:"filter"`
	Output      string `json:"output"`
	WithContent bool   `json:"withContent"`
	All         bool   `json:"all"`
	Raw         bool   `json:"raw"`
}

type ExportJob struct {
	ID          string    `json:"id"`
	Chat        string    `json:"chat"`
	Type        string    `json:"type"`
	Input       []int     `json:"input"`
	Thread      int       `json:"thread"`
	Filter      string    `json:"filter"`
	Output      string    `json:"output"`
	WithContent bool      `json:"withContent"`
	All         bool      `json:"all"`
	Raw         bool      `json:"raw"`
	Status      string    `json:"status"` // "running", "completed", "failed"
	Error       string    `json:"error,omitempty"`
	CreatedAt   time.Time `json:"createdAt"`
	UpdatedAt   time.Time `json:"updatedAt"`
}

type UserInfo struct {
	ID        int64  `json:"id"`
	Username  string `json:"username"`
	FirstName string `json:"firstName"`
	LastName  string `json:"lastName"`
	Phone     string `json:"phone"`
}

type AuthStatus struct {
	LoggedIn  bool      `json:"loggedIn"`
	Namespace string    `json:"namespace"`
	User      *UserInfo `json:"user,omitempty"`
	Error     string    `json:"error,omitempty"`
}
