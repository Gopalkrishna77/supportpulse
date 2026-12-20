# Builds the web app and publishes it to Netlify. Needs "npx netlify login" once.
# The API is separate: scripts/deploy-api.ps1.
$ErrorActionPreference = 'Stop'
$env:VITE_API_ORIGIN = 'https://supportpulse-api.onrender.com'
$site = 'a7d96f43-bbd2-44b7-bb7d-5f5dfef772d2'
$frontend = Join-Path $PSScriptRoot '..\frontend'
$out = Join-Path ([IO.Path]::GetTempPath()) 'supportpulse-web'

Push-Location $frontend
try {
    npm run build
    if ($LASTEXITCODE) { throw 'The build failed.' }
    if (Test-Path $out) { Remove-Item -Recurse -Force $out }
    Copy-Item -Recurse dist $out
}
finally { Pop-Location }

# Run outside the repository, so Netlify publishes these files as they are instead of building again.
Push-Location $out
try {
    npx --yes netlify-cli deploy --prod --dir . --site $site
    if ($LASTEXITCODE) { throw 'The upload failed.' }
}
finally { Pop-Location }
