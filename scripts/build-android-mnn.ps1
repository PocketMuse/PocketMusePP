param(
    [Parameter(Mandatory)][string] $MnnSource,
    [string] $Sdk = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
$runtime = Join-Path $project 'external/to-mnn-rust'
$build = Join-Path $project 'app/build/android-engine'
$output = Join-Path $runtime 'artifacts/native/aarch64-linux-android'
$ndk = Join-Path $Sdk 'ndk/27.1.12297006'
$source = (Resolve-Path -LiteralPath $MnnSource).Path
$cmake = Join-Path $Sdk 'cmake/3.22.1/bin/cmake.exe'
$ninja = Join-Path $Sdk 'cmake/3.22.1/bin/ninja.exe'

& $cmake -S "$runtime/native" -B $build -G Ninja "-DCMAKE_MAKE_PROGRAM=$ninja" `
    "-DMNN_SOURCE=$source" "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" `
    -DCMAKE_BUILD_TYPE=Release -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 `
    -DANDROID_STL=c++_shared -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $cmake --build $build --target MNN --parallel 8
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $cmake --install $build --strip --prefix $output
exit $LASTEXITCODE
