package cmd

import (
	"github.com/spf13/cobra"

	"github.com/iyear/tdl/app/daemon"
	"github.com/iyear/tdl/core/logctx"
)

func NewDaemon() *cobra.Command {
	var addr string

	cmd := &cobra.Command{
		Use:     "daemon",
		Short:   "Run tdl HTTP daemon for Android/UI clients",
		GroupID: groupTools.ID,
		RunE: func(cmd *cobra.Command, args []string) error {
			return daemon.Run(logctx.Named(cmd.Context(), "daemon"), addr)
		},
	}

	cmd.Flags().StringVar(&addr, "addr", "127.0.0.1:18765", "HTTP listen address")
	return cmd
}
