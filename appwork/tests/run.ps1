param(
    [string]$Jdk = 'D:\soft\HBuilderX.5.38\HBuilderX\plugins\amazon-corretto'
)
$ErrorActionPreference = 'Stop'
$base = Split-Path -Parent $PSScriptRoot
$native = Join-Path $base 'uni_modules\swd-usb\utssdk\app-android'
$out = Join-Path $base 'unpackage\protocol-test'
New-Item -Path $out -ItemType Directory -Force | Out-Null
& "$Jdk\bin\javac.exe" --release 8 -encoding UTF-8 -d $out "$native\Firmware.java" "$native\Protocol.java" "$PSScriptRoot\ProtocolTest.java"
if ($LASTEXITCODE) {throw "javac failed"}
& "$Jdk\bin\java.exe" -cp $out uts.sdk.modules.swdUsb.ProtocolTest
if ($LASTEXITCODE) {throw "protocol tests failed"}
