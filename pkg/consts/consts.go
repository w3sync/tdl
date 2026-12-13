package consts

import (
	"os"
	"path/filepath"
)

func init() {
	dir := os.Getenv("TDL_HOME")
	if dir == "" {
		var err error
		dir, err = os.UserHomeDir()
		if err != nil || dir == "/" {
			dir = os.TempDir()
		}
	}

	if err := InitPaths(dir); err != nil {
		panic(err)
	}
}

// InitPaths initializes TDL directories under the given home directory.
func InitPaths(dir string) error {
	HomeDir = dir
	DataDir = filepath.Join(dir, ".tdl")
	LogPath = filepath.Join(DataDir, "log")
	ExtensionsPath = filepath.Join(DataDir, "extensions")
	ExtensionsDataPath = filepath.Join(ExtensionsPath, "data")

	for _, p := range []string{DataDir, ExtensionsPath, ExtensionsDataPath} {
		if err := os.MkdirAll(p, 0o755); err != nil {
			return err
		}
	}
	return nil
}
