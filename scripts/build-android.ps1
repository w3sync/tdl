param(
    [string]$NdkBin = "$env:LOCALAPPDATA\Android\Sdk\ndk\28.2.13676358\toolchains\llvm\prebuilt\windows-x86_64\bin",
    [switch]$DebugOnly
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root

try {
    $jniDir = Join-Path $root "android\app\src\main\jniLibs"
    New-Item -ItemType Directory -Force -Path "$jniDir\arm64-v8a", "$jniDir\armeabi-v7a", "$jniDir\x86_64" | Out-Null

    Write-Host "Building tdl for android/arm64..."
    $env:GOOS = "android"
    $env:GOARCH = "arm64"
    $env:CGO_ENABLED = "0"
    go build -ldflags="-s -w" -o "$jniDir\arm64-v8a\libtdl.so" .

    if (Test-Path $NdkBin) {
        $env:CGO_ENABLED = "1"
        Write-Host "Building tdl for android/arm (armeabi-v7a)..."
        $env:GOARCH = "arm"
        $env:GOARM = "7"
        $env:CC = Join-Path $NdkBin "armv7a-linux-androideabi26-clang.cmd"
        go build -ldflags="-s -w" -o "$jniDir\armeabi-v7a\libtdl.so" .
        Remove-Item Env:\GOARM -ErrorAction SilentlyContinue

        Write-Host "Building tdl for android/amd64 (x86_64)..."
        $env:GOARCH = "amd64"
        $env:CC = Join-Path $NdkBin "x86_64-linux-android26-clang.cmd"
        go build -ldflags="-s -w" -o "$jniDir\x86_64\libtdl.so" .
    } else {
        Write-Warning "NDK not found at $NdkBin; skipping armeabi-v7a and x86_64."
    }

    Push-Location (Join-Path $root "android")
    try {
        if ($DebugOnly) {
            gradle assembleDebug
        } else {
            gradle assembleDebug assembleRelease
        }
    } finally {
        Pop-Location
    }
} finally {
    Pop-Location
}
