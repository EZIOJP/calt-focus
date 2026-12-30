param(
    [string]$Study = (Join-Path $PSScriptRoot '..\..\..\Cognitive-Aware Learning Tutor'),
    [string]$Sharp = (Join-Path $HOME 'Documents\antigravity\sharp-volta')
)
$ErrorActionPreference = 'Stop'
$target = Join-Path $PSScriptRoot '..\run\static_ipad'
New-Item -ItemType Directory -Force $target | Out-Null
& (Join-Path $Study 'node_modules\.bin\esbuild.cmd') (Join-Path $Study 'src\ipadFocus\main.tsx') --bundle --minify --jsx=automatic --target=safari16 "--outfile=$target\app.js"
if ($LASTEXITCODE) { throw 'Companion build failed' }
Copy-Item -LiteralPath (Join-Path $Study 'src\ipadFocus\style.css') -Destination "$target\app.css"
Copy-Item -LiteralPath (Join-Path $Study 'src\ipadFocus\index.html') -Destination "$target\index.html"
Copy-Item -LiteralPath (Join-Path $Study 'src\ipadFocus\app.webmanifest') -Destination "$target\app.webmanifest"
Copy-Item -LiteralPath "$Sharp\static\vendor\perfect-freehand.js" -Destination "$target\freehand.js"
Copy-Item -LiteralPath "$Sharp\static\canvas.js" -Destination "$target\canvas.js"
Copy-Item -LiteralPath "$PSScriptRoot\..\..\extensions\calt-gate-extension\icon.png" -Destination "$target\icon.png"
