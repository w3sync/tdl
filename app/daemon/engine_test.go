package daemon

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/stretchr/testify/require"

	"github.com/iyear/tdl/pkg/consts"
)

func TestIsDirectHTTPOrMagnetJob(t *testing.T) {
	require.True(t, isDirectHTTPOrMagnetJob(&DownloadJob{URLs: []string{"https://example.com/file.zip"}}))
	require.True(t, isDirectHTTPOrMagnetJob(&DownloadJob{URLs: []string{"http://example.com/a", "magnet:?xt=urn:btih:123"}}))
	require.False(t, isDirectHTTPOrMagnetJob(&DownloadJob{URLs: []string{"https://t.me/channel/123"}}))
	require.False(t, isDirectHTTPOrMagnetJob(&DownloadJob{URLs: []string{"https://telegram.me/channel/123"}}))
	require.False(t, isDirectHTTPOrMagnetJob(&DownloadJob{Files: []string{"/tmp/export.json"}}))
	require.False(t, isDirectHTTPOrMagnetJob(&DownloadJob{}))
}

func TestParseAria2ProgressLine(t *testing.T) {
	dl, tot, ok := parseAria2ProgressLine("[#2089b0 12MiB/48MiB(25%) CN:8 DL:4.2MiB ETA:8s]")
	require.True(t, ok)
	require.Equal(t, int64(12*1024*1024), dl)
	require.Equal(t, int64(48*1024*1024), tot)

	dl, tot, ok = parseAria2ProgressLine("[#123456 512KiB/2.5MiB(20%) CN:4 DL:1.0MiB]")
	require.True(t, ok)
	require.Equal(t, int64(512*1024), dl)
	require.Equal(t, int64(2.5*1024*1024), tot)

	dl, tot, ok = parseAria2ProgressLine("[#abcdef 1048576B/4194304B(25%) CN:4 DL:100000B]")
	require.True(t, ok)
	require.Equal(t, int64(1048576), dl)
	require.Equal(t, int64(4194304), tot)

	_, _, ok = parseAria2ProgressLine("FILE: /storage/emulated/0/Download/tdl/video.mp4")
	require.False(t, ok)
}

func TestBuildAria2Args(t *testing.T) {
	// Local tdl --serve URL must NOT use external proxy
	localArgs := buildAria2Args("/dl", 32, "socks5://127.0.0.1:1080", "--max-overall-download-limit=5M", "", "http://127.0.0.1:50000/123/456", true)
	joined := strings.Join(localArgs, " ")
	require.Contains(t, joined, "--continue=true")
	require.Contains(t, joined, "--file-allocation=none")
	require.Contains(t, joined, "--max-tries=5")
	require.Contains(t, joined, "--retry-wait=2")
	require.Contains(t, joined, "--max-connection-per-server=16") // clamped
	require.Contains(t, joined, "--split=16")
	require.NotContains(t, joined, "--all-proxy=")
	require.Contains(t, joined, "--max-overall-download-limit=5M")
	require.Equal(t, "http://127.0.0.1:50000/123/456", localArgs[len(localArgs)-1])

	// Direct external URL MUST include proxy and output override if set
	extArgs := buildAria2Args("/dl", 0, "http://proxy:8080", "", "custom.bin", "https://example.com/a.bin", false)
	extJoined := strings.Join(extArgs, " ")
	require.Contains(t, extJoined, "--all-proxy=http://proxy:8080")
	require.Contains(t, extJoined, "--max-connection-per-server=8") // default when <= 0
	require.Contains(t, extJoined, "--out=custom.bin")
}

func TestAria2CanHandleTelegramAndJSON(t *testing.T) {
	e := &aria2Engine{}
	require.True(t, e.CanHandle(&DownloadJob{URLs: []string{"https://t.me/channel/1"}}))
	require.True(t, e.CanHandle(&DownloadJob{Files: []string{"/tmp/tdl-export.json"}}))
	require.True(t, e.CanHandle(&DownloadJob{URLs: []string{"https://example.com/file.iso"}}))
	require.False(t, e.CanHandle(&DownloadJob{}))
}

func TestIsTransientNetErr(t *testing.T) {
	require.False(t, isTransientNetErr(nil))
	require.True(t, isTransientNetErr(os.ErrDeadlineExceeded))
	require.True(t, isTransientNetErr(errString("dial tcp: connect: network is unreachable")))
	require.True(t, isTransientNetErr(errString("read tcp: connection reset by peer")))
	require.False(t, isTransientNetErr(errString("permission denied")))
}

type errString string

func (e errString) Error() string { return string(e) }

func TestPreviewJSONAndLogs(t *testing.T) {
	tmp := t.TempDir()
	origLog := consts.LogPath
	consts.LogPath = filepath.Join(tmp, "log")
	defer func() { consts.LogPath = origLog }()
	require.NoError(t, os.MkdirAll(consts.LogPath, 0o755))

	jsonPath := filepath.Join(tmp, "sample.json")
	content := `{"id": 12345, "messages": [{"id": 1, "type": "document", "file": "a.mp4"}, {"id": 2, "type": "photo", "file": "b.jpg"}]}`
	require.NoError(t, os.WriteFile(jsonPath, []byte(content), 0o644))

	m := &Manager{}
	preview, err := m.PreviewJSON(jsonPath)
	require.NoError(t, err)
	require.Equal(t, int64(12345), preview.ChatID)
	require.Equal(t, 2, preview.Count)
	require.Equal(t, "a.mp4", preview.Items[0].File)

	logFile := filepath.Join(consts.LogPath, "latest.log")
	require.NoError(t, os.WriteFile(logFile, []byte("line1\nline2\nline3\n"), 0o644))
	lines := m.ReadLogs(2)
	require.Equal(t, []string{"line2", "line3"}, lines)

	require.NoError(t, m.ClearLogs())
	linesAfter := m.ReadLogs(10)
	require.Equal(t, []string{""}, linesAfter)
}
