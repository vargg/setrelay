package relay

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"mime"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
)

const uploadLimit = 8 << 20

type api struct {
	store  Store
	logger *log.Logger
	mu     sync.Mutex
}

func newHandler(store Store, pairing *enrollment, logger *log.Logger) http.Handler {
	a := &api{store: store, logger: logger}
	authorized := func(next http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
			if !ok || !pairing.authorized(token) {
				w.Header().Set("WWW-Authenticate", "Bearer")
				writeError(w, http.StatusUnauthorized, "unauthorized", "Pair this device to sync")
				return
			}
			next(w, r)
		}
	}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /v1/bootstrap", authorized(a.bootstrap))
	mux.HandleFunc("PUT /v1/sessions/{uuid}", authorized(a.upload))
	mux.HandleFunc("POST /v1/pair/redeem", func(w http.ResponseWriter, r *http.Request) {
		pairing.redeem(w, r, func(err error) { logger.Printf("save paired device: %v", err) })
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		mux.ServeHTTP(w, r)
	})
}

func (a *api) bootstrap(w http.ResponseWriter, _ *http.Request) {
	snapshot, err := a.store.Bootstrap()
	if err != nil {
		a.logger.Printf("bootstrap: %v", err)
		writeError(w, http.StatusInternalServerError, "data_error", "Server data could not be read")
		return
	}
	writeJSON(w, http.StatusOK, snapshot)
}

func (a *api) upload(w http.ResponseWriter, r *http.Request) {
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || mediaType != "application/json" {
		writeError(w, http.StatusUnsupportedMediaType, "content_type", "Use application/json")
		return
	}
	raw, err := io.ReadAll(http.MaxBytesReader(w, r.Body, uploadLimit))
	if err != nil {
		var tooLarge *http.MaxBytesError
		if errors.As(err, &tooLarge) {
			writeError(w, http.StatusRequestEntityTooLarge, "too_large", "Upload exceeds 8 MiB")
		} else {
			writeError(w, http.StatusBadRequest, "invalid_body", "Could not read upload")
		}
		return
	}
	var session Session
	decoder := json.NewDecoder(bytes.NewReader(raw))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&session); err != nil || decoder.Decode(new(any)) != io.EOF {
		writeError(w, http.StatusBadRequest, "invalid_json", "Expected a single v1 workout object")
		return
	}
	if session.UUID != r.PathValue("uuid") {
		writeError(w, http.StatusBadRequest, "uuid_mismatch", "Session UUID must match the path")
		return
	}
	if err := session.Validate(); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_session", err.Error())
		return
	}
	a.mu.Lock()
	path, created, err := a.store.Save(session, raw)
	a.mu.Unlock()
	if errors.Is(err, ErrConflict) {
		writeError(w, http.StatusConflict, "session_conflict", err.Error())
		return
	}
	if err != nil {
		a.logger.Printf("save %s: %v", session.UUID, err)
		writeError(w, http.StatusInternalServerError, "save_error", "Server could not save the workout")
		return
	}
	status := http.StatusOK
	if created {
		status = http.StatusCreated
		a.logger.Printf("Saved %s", path)
	}
	writeJSON(w, status, map[string]string{"uuid": session.UUID})
}

func writeError(w http.ResponseWriter, status int, code, message string) {
	writeJSON(w, status, map[string]string{"error": code, "message": message})
}

func writeJSON(w http.ResponseWriter, status int, response any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(response)
}

func lockFile(path string) (*os.File, error) {
	file, err := os.OpenFile(path, os.O_CREATE|os.O_RDWR, 0600)
	if err != nil {
		return nil, err
	}
	if err := syscall.Flock(int(file.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		file.Close()
		if errors.Is(err, syscall.EWOULDBLOCK) {
			return nil, fmt.Errorf("another process holds %s", path)
		}
		return nil, err
	}
	return file, nil
}

type ServeOptions struct {
	Listen      string
	Pair        bool
	PairAddress string
	Output      io.Writer
}

func Serve(ctx context.Context, store Store, options ServeOptions, logger *log.Logger) error {
	if !options.Pair && options.PairAddress != "" {
		return fmt.Errorf("--pair-address requires --pair")
	}
	lock, err := store.lock()
	if err != nil {
		return err
	}
	defer lock.Close()
	if _, err := store.Bootstrap(); err != nil {
		return err
	}
	creds, err := loadCredentials(store.Dir)
	if err != nil {
		return err
	}
	cert, err := creds.issueLeaf(time.Now())
	if err != nil {
		return err
	}
	pairing, err := loadEnrollment(store.Dir, time.Now)
	if err != nil {
		return err
	}
	listener, err := net.Listen("tcp", options.Listen)
	if err != nil {
		return err
	}
	defer listener.Close()
	if options.Pair {
		address, err := advertisedAddress(listener.Addr().(*net.TCPAddr), options.PairAddress)
		if err != nil {
			return err
		}
		code, expires, err := pairing.createCode(address, cert.Certificate[1])
		if err != nil {
			return err
		}
		if err := writePairingQR(options.Output, code, expires); err != nil {
			return err
		}
	}
	logger.Printf("Serving HTTPS on %s", listener.Addr())
	server := &http.Server{
		Handler:           newHandler(store, pairing, logger),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       20 * time.Second,
		WriteTimeout:      30 * time.Second,
		IdleTimeout:       60 * time.Second,
		TLSConfig:         &tls.Config{MinVersion: tls.VersionTLS12, Certificates: []tls.Certificate{cert}},
	}
	done := make(chan error, 1)
	go func() {
		done <- server.ServeTLS(listener, "", "")
	}()
	select {
	case err := <-done:
		return err
	case <-ctx.Done():
		shutdown, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		return server.Shutdown(shutdown)
	}
}

func (s Store) lock() (*os.File, error) {
	state, err := stateDir(s.Dir)
	if err != nil {
		return nil, err
	}
	return lockFile(filepath.Join(state, "serve.lock"))
}
