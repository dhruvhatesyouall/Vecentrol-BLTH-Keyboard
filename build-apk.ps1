param(
    [string]$SdkRoot = $env:ANDROID_HOME,
    [string]$AndroidJar,
    [string]$BuildToolsDir
)

$ErrorActionPreference = 'Stop'
if (!$SdkRoot) { $SdkRoot = $env:ANDROID_SDK_ROOT }
if (!$SdkRoot -and $env:LOCALAPPDATA) {
    $SdkRoot = Join-Path $env:LOCALAPPDATA 'Android/Sdk'
}
if (!$AndroidJar -and $SdkRoot) {
    $AndroidJar = Join-Path $SdkRoot 'platforms/android-35/android.jar'
}
if (!$BuildToolsDir -and $SdkRoot) {
    $BuildToolsDir = Join-Path $SdkRoot 'build-tools/35.0.0'
}
if (!$AndroidJar -or !(Test-Path -LiteralPath $AndroidJar -PathType Leaf)) {
    throw 'Install Android SDK Platform 35 or supply -AndroidJar.'
}
if (!$BuildToolsDir -or !(Test-Path -LiteralPath $BuildToolsDir -PathType Container)) {
    throw 'Install Android SDK Build-Tools 35.0.0 or supply -BuildToolsDir.'
}

$sdk = (Resolve-Path -LiteralPath $AndroidJar).Path
$tools = (Resolve-Path -LiteralPath $BuildToolsDir).Path
Push-Location -LiteralPath $PSScriptRoot
try {
    $build = (New-Item -ItemType Directory -Force 'build').FullName
    $classes = (New-Item -ItemType Directory -Force 'build/classes').FullName
    $output = $build
    function Invoke-Checked([string]$program, [string[]]$arguments) {
        & $program @arguments
        if ($LASTEXITCODE -ne 0) { throw "$program failed with exit code $LASTEXITCODE" }
    }
    Invoke-Checked "$tools/aapt2.exe" @('compile','--dir','res','-o',"$build/resources.zip")
    Invoke-Checked "$tools/aapt2.exe" @('link','-I',$sdk,'--manifest','AndroidManifest.xml','-o',"$build/resources.apk","$build/resources.zip")
    $sourceFiles = @(Get-ChildItem 'src' -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
    Invoke-Checked 'javac' (@('--release','17','-encoding','UTF-8','-Xlint:all','-classpath',$sdk,'-d',$classes) + $sourceFiles)
    Invoke-Checked 'jar' @('--create','--file',"$build/program.jar",'-C',$classes,'.')
    Invoke-Checked "$tools/d8.bat" @('--min-api','33','--lib',$sdk,'--output',$build,"$build/program.jar")
    Copy-Item -LiteralPath "$build/resources.apk" -Destination "$build/unsigned.apk" -Force
    Invoke-Checked 'jar' @('--update','--file',"$build/unsigned.apk",'-C',$build,'classes.dex')
    Invoke-Checked "$tools/zipalign.exe" @('-f','4',"$build/unsigned.apk","$build/aligned.apk")
    $key = "$build/test-signing.jks"
    if (!(Test-Path -LiteralPath $key)) {
        Invoke-Checked 'keytool' @('-genkeypair','-storetype','JKS','-keystore',$key,'-storepass','android','-keypass','android','-alias','vecentroltest','-dname','CN=Vecentrol Board Test','-keyalg','RSA','-keysize','2048','-validity','3650')
    }
    $apk = "$output/Vecentrol Board.apk"
    Invoke-Checked "$tools/apksigner.bat" @('sign','--ks',$key,'--ks-pass','pass:android','--key-pass','pass:android','--out',$apk,"$build/aligned.apk")
    Invoke-Checked "$tools/apksigner.bat" @('verify','--verbose','--print-certs',$apk)
    Invoke-Checked "$tools/zipalign.exe" @('-c','4',$apk)
    Invoke-Checked "$tools/aapt2.exe" @('dump','badging',$apk)
    Get-FileHash -LiteralPath $apk -Algorithm SHA256
} finally {
    Pop-Location
}
