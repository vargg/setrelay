package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"

	"setrelay/internal/relay"
)

var version = "dev"

const usage = `Usage:
  setrelay version
  setrelay validate --data-dir DIR
  setrelay pair --data-dir DIR --out FILE
  setrelay serve --data-dir DIR [--listen ADDRESS]
  setrelay import-csv --data-dir DIR
  setrelay export --data-dir DIR

Export writes CSV to standard output.`

func main() {
	if err := run(os.Args[1:], os.Stdout, os.Stderr); err != nil {
		if !errors.Is(err, flag.ErrHelp) {
			fmt.Fprintln(os.Stderr, "setrelay:", err)
			os.Exit(1)
		}
	}
}

func run(args []string, out, stderr io.Writer) error {
	if len(args) == 0 {
		fmt.Fprintln(stderr, usage)
		return errors.New("a command is required")
	}
	switch args[0] {
	case "help", "-h", "--help":
		_, err := fmt.Fprintln(out, usage)
		return err
	case "version":
		if len(args) != 1 {
			return errors.New("version takes no arguments")
		}
		_, err := fmt.Fprintf(out, "setrelay %s\n", version)
		return err
	case "validate", "pair", "serve", "import-csv", "export":
	default:
		fmt.Fprintln(stderr, usage)
		return fmt.Errorf("unknown command %q", args[0])
	}
	flags := flag.NewFlagSet(args[0], flag.ContinueOnError)
	flags.SetOutput(stderr)
	dir := flags.String("data-dir", "", "existing SetRelay data directory")
	var output, listen string
	switch args[0] {
	case "pair":
		flags.StringVar(&output, "out", "", "path for the private pairing file")
	case "serve":
		flags.StringVar(&listen, "listen", ":8443", "server listen address")
	}
	if err := flags.Parse(args[1:]); err != nil {
		return err
	}
	if *dir == "" || flags.NArg() != 0 {
		return errors.New("specify --data-dir and no positional arguments")
	}
	root, err := filepath.Abs(*dir)
	if err != nil {
		return err
	}
	info, err := os.Stat(root)
	if err != nil {
		return err
	}
	if !info.IsDir() {
		return fmt.Errorf("%s is not a directory", root)
	}
	store := relay.Store{Dir: root}
	switch args[0] {
	case "validate":
		snapshot, err := store.Bootstrap()
		if err != nil {
			return err
		}
		_, err = fmt.Fprintf(out, "Validated plan %s and workout history (%d exercises)\n", snapshot.PlanRevision, len(snapshot.Catalog))
		return err
	case "pair":
		if output == "" {
			return errors.New("specify --out for the pairing file")
		}
		if err := relay.WritePairing(root, output); err != nil {
			return err
		}
		_, err = fmt.Fprintf(out, "Wrote pairing file %s\n", output)
		return err
	case "serve":
		ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
		defer cancel()
		return relay.Serve(ctx, store, listen, log.New(stderr, "setrelay: ", log.LstdFlags))
	case "import-csv":
		result, err := store.ImportCSV()
		if err != nil {
			return err
		}
		_, err = fmt.Fprintf(out, "Imported %d CSV sessions (%d already present)\n", result.Created, result.Existing)
		return err
	default:
		return store.Export(out)
	}
}
