package daemon

import (
	"context"
	"encoding/json"
	"net"
	"net/http"
	"os"
	"strconv"
	"time"

	"github.com/gorilla/mux"
	"go.uber.org/zap"

	"github.com/iyear/tdl/core/logctx"
	"github.com/iyear/tdl/pkg/consts"
	"github.com/iyear/tdl/pkg/kv"
)

func Run(ctx context.Context, addr string) error {
	ctx, cancelDaemon := context.WithCancel(ctx)
	defer cancelDaemon()

	logger := logctx.From(ctx)
	mgr := NewManager(ctx, kv.From(ctx), logger)

	r := mux.NewRouter()
	api := r.PathPrefix("/api").Subrouter()

	api.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":      true,
			"version": consts.Version,
			"home":    consts.HomeDir,
			"dataDir": consts.DataDir,
			"pid":     os.Getpid(),
		})
	}).Methods(http.MethodGet)

	api.HandleFunc("/shutdown", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
		go func() {
			time.Sleep(100 * time.Millisecond)
			cancelDaemon()
		}()
	}).Methods(http.MethodPost)

	// Engines & helper binaries
	api.HandleFunc("/engines", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]any{"engines": mgr.ListEngines()})
	}).Methods(http.MethodGet)

	// Logs
	api.HandleFunc("/logs", func(w http.ResponseWriter, r *http.Request) {
		lines := 200
		if v := r.URL.Query().Get("lines"); v != "" {
			if n, err := strconv.Atoi(v); err == nil && n > 0 {
				lines = n
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"lines": mgr.ReadLogs(lines)})
	}).Methods(http.MethodGet)

	api.HandleFunc("/logs", func(w http.ResponseWriter, r *http.Request) {
		if err := mgr.ClearLogs(); err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	}).Methods(http.MethodDelete)

	// JSON Preview (for deselecting files before download)
	api.HandleFunc("/json/preview", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Path string `json:"path"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		preview, err := mgr.PreviewJSON(body.Path)
		if err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, preview)
	}).Methods(http.MethodPost)

	// Settings
	api.HandleFunc("/settings", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, mgr.GetSettings())
	}).Methods(http.MethodGet)

	api.HandleFunc("/settings", func(w http.ResponseWriter, r *http.Request) {
		var s Settings
		if err := json.NewDecoder(r.Body).Decode(&s); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, mgr.UpdateSettings(s))
	}).Methods(http.MethodPut)

	// Namespaces
	api.HandleFunc("/namespaces", func(w http.ResponseWriter, r *http.Request) {
		ns, err := mgr.Namespaces()
		if err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"namespaces": ns})
	}).Methods(http.MethodGet)

	// Auth
	api.HandleFunc("/auth/status", func(w http.ResponseWriter, r *http.Request) {
		ns := r.URL.Query().Get("ns")
		writeJSON(w, http.StatusOK, mgr.AuthStatus(r.Context(), ns))
	}).Methods(http.MethodGet)

	api.HandleFunc("/auth/logout", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Namespace string `json:"namespace"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		if err := mgr.Logout(r.Context(), body.Namespace); err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	}).Methods(http.MethodPost)

	api.HandleFunc("/auth/code/start", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Phone     string `json:"phone"`
			Namespace string `json:"namespace"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		id, err := mgr.StartCodeAuth(body.Phone, body.Namespace)
		if err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"sessionId": id})
	}).Methods(http.MethodPost)

	api.HandleFunc("/auth/code/verify", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			SessionID string `json:"sessionId"`
			Code      string `json:"code"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		if err := mgr.SubmitCode(body.SessionID, body.Code); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	}).Methods(http.MethodPost)

	api.HandleFunc("/auth/code/password", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			SessionID string `json:"sessionId"`
			Password  string `json:"password"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		if err := mgr.SubmitPassword(body.SessionID, body.Password); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	}).Methods(http.MethodPost)

	api.HandleFunc("/auth/qr/start", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Namespace string `json:"namespace"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		id, err := mgr.StartQRAuth(body.Namespace)
		if err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"sessionId": id})
	}).Methods(http.MethodPost)

	api.HandleFunc("/auth/qr/password", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			SessionID string `json:"sessionId"`
			Password  string `json:"password"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		if err := mgr.SubmitPassword(body.SessionID, body.Password); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	}).Methods(http.MethodPost)

	api.HandleFunc("/auth/session/{id}", func(w http.ResponseWriter, r *http.Request) {
		id := mux.Vars(r)["id"]
		info, ok := mgr.GetAuthSession(id)
		if !ok {
			writeJSON(w, http.StatusNotFound, map[string]any{"error": "session not found"})
			return
		}
		writeJSON(w, http.StatusOK, info)
	}).Methods(http.MethodGet)

	// Chats & Export
	api.HandleFunc("/chats", func(w http.ResponseWriter, r *http.Request) {
		refresh := r.URL.Query().Get("refresh") == "true"
		chats, err := mgr.ListChats(r.Context(), refresh)
		if err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"chats": chats})
	}).Methods(http.MethodGet)

	api.HandleFunc("/export", func(w http.ResponseWriter, r *http.Request) {
		var req ExportRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		job, err := mgr.StartExport(req)
		if err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, job)
	}).Methods(http.MethodPost)

	api.HandleFunc("/export/{id}", func(w http.ResponseWriter, r *http.Request) {
		job, ok := mgr.GetExport(mux.Vars(r)["id"])
		if !ok {
			writeJSON(w, http.StatusNotFound, map[string]any{"error": "export not found"})
			return
		}
		writeJSON(w, http.StatusOK, job)
	}).Methods(http.MethodGet)

	// Downloads
	api.HandleFunc("/downloads", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]any{"downloads": mgr.ListDownloads()})
	}).Methods(http.MethodGet)

	api.HandleFunc("/downloads", func(w http.ResponseWriter, r *http.Request) {
		var req DownloadRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		job, err := mgr.StartDownload(req)
		if err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		writeJSON(w, http.StatusOK, job)
	}).Methods(http.MethodPost)

	api.HandleFunc("/downloads/{id}/pause", func(w http.ResponseWriter, r *http.Request) {
		job, err := mgr.PauseDownload(mux.Vars(r)["id"])
		if err != nil {
			writeError(w, http.StatusNotFound, err)
			return
		}
		writeJSON(w, http.StatusOK, job)
	}).Methods(http.MethodPost)

	api.HandleFunc("/downloads/{id}/resume", func(w http.ResponseWriter, r *http.Request) {
		job, err := mgr.ResumeDownload(mux.Vars(r)["id"])
		if err != nil {
			writeError(w, http.StatusNotFound, err)
			return
		}
		writeJSON(w, http.StatusOK, job)
	}).Methods(http.MethodPost)

	api.HandleFunc("/downloads/{id}/cancel", func(w http.ResponseWriter, r *http.Request) {
		job, err := mgr.CancelDownload(mux.Vars(r)["id"])
		if err != nil {
			writeError(w, http.StatusNotFound, err)
			return
		}
		writeJSON(w, http.StatusOK, job)
	}).Methods(http.MethodPost)

	api.HandleFunc("/downloads/{id}", func(w http.ResponseWriter, r *http.Request) {
		if err := mgr.DeleteDownload(mux.Vars(r)["id"]); err != nil {
			writeError(w, http.StatusInternalServerError, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	}).Methods(http.MethodDelete)

	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return err
	}
	logger.Info("tdl daemon listening", zap.String("addr", ln.Addr().String()))

	srv := &http.Server{
		Handler:           r,
		ReadHeaderTimeout: 15 * time.Second,
	}

	errCh := make(chan error, 1)
	go func() {
		if err := srv.Serve(ln); err != nil && err != http.ErrServerClosed {
			errCh <- err
		}
		close(errCh)
	}()

	select {
	case <-ctx.Done():
		shutCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutCtx)
		return nil
	case err := <-errCh:
		return err
	}
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func writeError(w http.ResponseWriter, code int, err error) {
	writeJSON(w, code, map[string]any{"error": err.Error()})
}
