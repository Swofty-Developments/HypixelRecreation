package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"

	tea "charm.land/bubbletea/v2"
	"github.com/Swofty-Developments/HypixelRecreation/setup/internal/installer"
	"github.com/Swofty-Developments/HypixelRecreation/setup/internal/tui"
)

const headlessEnv = "HYPIXEL_INSTALLER_HEADLESS"

func main() { os.Exit(runCLI(context.Background(), os.Args[1:], os.Stdout, os.Stderr)) }

func runCLI(ctx context.Context, args []string, stdout, stderr io.Writer) int {
	var opts installer.HeadlessOptions
	var doctor bool
	var reportPath string
	headless := os.Getenv(headlessEnv) != ""
	flags := flag.NewFlagSet("skyblock-installer", flag.ContinueOnError)
	flags.SetOutput(stderr)
	flags.StringVar(&opts.InstallDir, "dir", installer.DefaultInstallDir(), "installation directory")
	flags.BoolVar(&headless, "headless", headless, "install without the interactive interface")
	flags.BoolVar(&doctor, "doctor", false, "diagnose startup without installing, pulling, or starting containers")
	flags.StringVar(&reportPath, "report", "", "write doctor output to a new private file (requires --doctor)")
	flags.StringVar(&opts.SourceRepo, "source", "", "use a local repository checkout instead of cloning from GitHub")
	flags.StringVar(&opts.Servers, "servers", "", "comma separated server types to install, or all")
	flags.StringVar(&opts.Services, "services", "", "comma separated services to install, or all")
	flags.StringVar(&opts.BindIP, "bind-ip", "", "address the proxy binds to")
	flags.StringVar(&opts.APIPort, "api-port", "", "port the API service listens on")
	flags.BoolVar(&opts.OnlineMode, "online-mode", true, "require players to be authenticated with Mojang")
	flags.BoolVar(&opts.ExposePorts, "expose-ports", false, "publish the MongoDB and Redis ports on the host")
	flags.BoolVar(&opts.Reinstall, "reinstall", false, "remove a previous installation before installing")
	flags.BoolVar(&opts.NoStart, "no-start", false, "build the images without starting the containers")
	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return 0
		}
		return 2
	}
	if flags.NArg() != 0 {
		fmt.Fprintln(stderr, "unexpected positional arguments; use --help")
		return 2
	}
	if reportPath != "" && !doctor {
		fmt.Fprintln(stderr, "--report requires --doctor; no installation was started")
		return 2
	}
	if doctor {
		destination := stdout
		var file *os.File
		if reportPath != "" {
			var err error
			file, err = os.OpenFile(reportPath, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o600)
			if err != nil {
				fmt.Fprintf(stderr, "cannot create private report (existing files are not overwritten): %v\n", err)
				return 1
			}
			destination = file
		}
		err := installer.RunDoctor(ctx, opts.InstallDir, destination)
		if file != nil {
			if closeErr := file.Close(); closeErr != nil {
				fmt.Fprintf(stderr, "cannot close diagnostic report: %v\n", closeErr)
				return 1
			}
			fmt.Fprintf(stderr, "Diagnostic report saved to %s; review it before sharing.\n", reportPath)
		}
		if err != nil {
			fmt.Fprintf(stderr, "diagnostics: %v\n", err)
			return 1
		}
		return 0
	}
	if headless {
		if err := installer.RunHeadless(ctx, opts, stdout); err != nil {
			fmt.Fprintf(stderr, "installer failed: %v\n", err)
			return 1
		}
		return 0
	}
	model := tui.New(opts.InstallDir)
	program := tea.NewProgram(model)
	if _, err := program.Run(); err != nil {
		fmt.Fprintf(stderr, "installer failed: %v\n", err)
		return 1
	}
	return 0
}
