$ErrorActionPreference = "Stop"
$outDir = Join-Path $PSScriptRoot "out"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$files = Get-ChildItem -Path (Join-Path $PSScriptRoot "src") -Filter *.java | ForEach-Object { $_.FullName }
& javac -d $outDir $files
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
& java -cp $outDir Main