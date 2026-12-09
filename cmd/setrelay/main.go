package main

import (
	"fmt"
	"os"
)

var version = "dev"

const usage = "Usage: setrelay version"

func main() {
	if len(os.Args) == 2 {
		switch os.Args[1] {
		case "version":
			fmt.Printf("setrelay %s\n", version)
			return
		case "-h", "--help":
			fmt.Println(usage)
			return
		}
	}

	fmt.Fprintln(os.Stderr, usage)
	os.Exit(2)
}
