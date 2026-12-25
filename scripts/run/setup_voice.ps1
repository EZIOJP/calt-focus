# Run locally. -RePair invalidates existing phone pairings.
param([switch]$RePair)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$dir = Join-Path $root '.cache/voice'
$exe = Join-Path $dir 'env/Scripts/python.exe'
New-Item -ItemType Directory -Force -Path "$dir/base" | Out-Null
if (!(Test-Path $exe)) {
    py -3.11 -m venv "$dir/env"
    if ($LASTEXITCODE) { throw 'Python 3.11 required' }
}
& $exe -m pip install 'faster-whisper==1.2.1' 'qrcode[pil]==8.2'
if ($LASTEXITCODE) { throw 'Voice package installation failed' }
foreach ($f in 'config.json','vocabulary.txt','tokenizer.json','model.bin') {
    $path = Join-Path $dir "base/$f"
    if (!(Test-Path $path)) {
        curl.exe -fsSL --retry 2 "https://huggingface.co/Systran/faster-whisper-base/resolve/main/$f" -o "$path.partial"
        if ($LASTEXITCODE) { throw "Download failed for $f" }
        Move-Item -LiteralPath "$path.partial" -Destination $path
    }
}
& $exe -c "from faster_whisper import WhisperModel; import sys; WhisperModel(sys.argv[1],device='cpu',compute_type='int8',local_files_only=True)" "$dir/base"
if ($LASTEXITCODE) { throw 'Local model check failed' }
if ($RePair -or !(Test-Path "$dir/token") -or !(Test-Path "$dir/pair.png")) {
    & $exe "$PSScriptRoot/voice_worker.py" --pair
    if ($LASTEXITCODE) { throw 'Start the PC hub to generate its TLS certificate first' }
}
Write-Output "Private voice pairing QR at $dir/pair.png"
