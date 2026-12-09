<#
 Publica una release de RepMe en GitHub (prototipodigitaldev/RepMe) con el update.json que lee la app.
 Uso:
   .\scripts\publicar-release.ps1 -Prueba -Notas "punto 1","punto 2"   (no sube nada, no usa VirusTotal)
   .\scripts\publicar-release.ps1 -Notas "punto 1","punto 2"           (real: compila, analiza, publica)
 -Notas acepta varios textos (uno por punto) o un solo texto con saltos de linea: cada linea sale como "- punto"
 en el cuerpo de la release (Markdown) y la app la muestra como "• punto".
 Opciones: -SinCompilar reutiliza las APK ya compiladas; -NotasArchivo <ruta> lee el changelog de un archivo
 (se publica tal cual, ya en Markdown).
#>
param(
    [switch]$Prueba,
    [switch]$SinCompilar,
    [string[]]$Notas,
    [string]$NotasArchivo
)

$ErrorActionPreference = 'Stop'

$Repo        = 'prototipodigitaldev/RepMe'
$CertFijado  = '07ce3d20e7be21b55f856c28b7a3d2586294433a7e1633a382f6d39aadfdf4e8'
$Abis        = @('arm64-v8a', 'armeabi-v7a')
$ClaveVT     = Join-Path $env:USERPROFILE '.mitube\virustotal.key'

# Raiz del repo = carpeta padre de scripts\
$Raiz = Split-Path -Parent $PSScriptRoot
Set-Location $Raiz

function Info($m)  { Write-Host $m -ForegroundColor Cyan }
function Aviso($m) { Write-Host "AVISO: $m" -ForegroundColor Yellow }
function Falla($m) { throw $m }

# Ejecuta un programa nativo sin que su stderr se convierta en error de PowerShell 5.1.
# Devuelve @{ Codigo; Salida }.
function Invoke-Nativo([string]$exe, [string[]]$args_) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $salida = & $exe @args_ 2>&1 | ForEach-Object { "$_" }
        $codigo = $LASTEXITCODE
    } finally { $ErrorActionPreference = $prev }
    return @{ Codigo = $codigo; Salida = ($salida -join "`n") }
}

if ($Prueba) { Info '*** MODO DE PRUEBA: no se usa VirusTotal ni se publica nada ***' }

# --- 1. Version ---------------------------------------------------------------
$gradleApp = Join-Path $Raiz 'smarttubemobile\build.gradle'
$txt = Get-Content -Raw -Encoding UTF8 $gradleApp
if ($txt -notmatch '(?m)^\s*versionCode\s+(\d+)') { Falla 'No encuentro versionCode en smarttubemobile/build.gradle' }
$versionCode = [int]$Matches[1]
if ($txt -notmatch '(?m)^\s*versionName\s+"([^"]+)"') { Falla 'No encuentro versionName en smarttubemobile/build.gradle' }
$versionName = $Matches[1]
$tag = "v$versionName"
Info "Version: $versionName (versionCode $versionCode), tag $tag"

# --- Notas --------------------------------------------------------------------
$changelog = ''
if ($NotasArchivo) {
    if (-not (Test-Path $NotasArchivo)) { Falla "No existe el archivo de notas: $NotasArchivo" }
    $changelog = (Get-Content -Raw -Encoding UTF8 $NotasArchivo).Trim()
}
if ($Notas) {
    # Un punto por linea: se acepta un array o un texto con saltos de linea. Se quita la vineta que ya traiga
    # ("- ", "* ", "• ") para no duplicarla, y se deja una sola "- " por punto (lista Markdown).
    $puntos = foreach ($n in $Notas) {
        foreach ($l in ($n -split "?
")) {
            $t = $l.Trim()
            if ($t) { '- ' + ($t -replace '^([-*+•]|\d+[.)])\s+', '') }
        }
    }
    $changelog = (($changelog, ($puntos -join "`n")) | Where-Object { $_ }) -join "`n`n"
}
if (-not $changelog) {
    if ($Prueba) { Aviso 'Sin notas (changelog vacio).' }
    else {
        $r = Read-Host 'No diste -Notas ni -NotasArchivo. Publicar SIN changelog? (s/N)'
        if ($r -notmatch '^[sSyY]') { Falla 'Abortado: falta el changelog (usa -Notas o -NotasArchivo).' }
    }
}

# --- 2. Comprobaciones previas -------------------------------------------------
$gh = Get-Command gh -ErrorAction SilentlyContinue
if (-not $gh) {
    if ($Prueba) { Aviso 'gh no esta instalado.' } else { Falla 'Falta gh (GitHub CLI).' }
} else {
    $a = Invoke-Nativo 'gh' @('auth', 'status')
    if ($a.Codigo -ne 0) {
        if ($Prueba) { Aviso 'gh no tiene sesion iniciada (gh auth login).' } else { Falla 'gh no tiene sesion iniciada: corre gh auth login.' }
    }
    $v = Invoke-Nativo 'gh' @('release', 'view', $tag, '--repo', $Repo)
    if ($v.Codigo -eq 0) {
        if ($Prueba) { Aviso "La release $tag ya existe en $Repo." } else { Falla "La release $tag ya existe en $Repo. Sube versionName antes de publicar." }
    }
}
$sucio = Invoke-Nativo 'git' @('status', '--porcelain')
if ($sucio.Salida.Trim()) { Aviso 'git status no esta limpio (hay cambios sin commit).' }

$hayClaveVT = Test-Path $ClaveVT
if ($Prueba) {
    if ($hayClaveVT) { Info 'Clave de VirusTotal: existe.' } else { Aviso 'Clave de VirusTotal: NO existe (~/.mitube/virustotal.key).' }
} elseif (-not $hayClaveVT) {
    Falla "Falta la clave de VirusTotal: $ClaveVT"
}

# --- 3. Compilar ---------------------------------------------------------------
if (-not $SinCompilar) {
    Info 'Compilando :smarttubemobile:assembleStstableRelease ...'
    & "$Raiz\gradlew.bat" ':smarttubemobile:assembleStstableRelease'
    if ($LASTEXITCODE -ne 0) { Falla "La compilacion fallo (codigo $LASTEXITCODE)." }
}

# --- 4. APK, firma y hash ------------------------------------------------------
$dirApk = Join-Path $Raiz 'smarttubemobile\build\outputs\apk\ststable\release'

function Buscar-Apksigner {
    $sdks = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
    $lp = Join-Path $Raiz 'local.properties'
    if (Test-Path $lp) {
        $l = Get-Content $lp | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
        if ($l) { $sdks += (($l -replace '^\s*sdk\.dir\s*=', '').Trim() -replace '\\:', ':' -replace '\\\\', '\') }
    }
    foreach ($s in $sdks) {
        if (-not $s) { continue }
        $bt = Join-Path $s 'build-tools'
        if (-not (Test-Path $bt)) { continue }
        $cand = Get-ChildItem $bt -Directory | Sort-Object { try { [version]$_.Name } catch { [version]'0.0' } } -Descending
        foreach ($c in $cand) {
            $p = Join-Path $c.FullName 'apksigner.bat'
            if (Test-Path $p) { return $p }
        }
    }
    return $null
}
$apksigner = Buscar-Apksigner
if (-not $apksigner) { Falla 'No encuentro apksigner.bat (revisa ANDROID_HOME, ANDROID_SDK_ROOT o sdk.dir en local.properties).' }

$apks = [ordered]@{}
foreach ($abi in $Abis) {
    $nombre = "RepMe-ststable-$abi-release.apk"
    $ruta = Join-Path $dirApk $nombre
    if (-not (Test-Path $ruta)) { Falla "No existe la APK $ruta (si la firma no esta configurada, puede llamarse ...-unsigned.apk)." }

    $f = Invoke-Nativo $apksigner @('verify', '--print-certs', $ruta)
    if ($f.Codigo -ne 0) { Falla "apksigner no verifica $nombre (¿sin firmar?):`n$($f.Salida)" }
    if ($f.Salida -notmatch '(?i)certificate SHA-256 digest:\s*([0-9a-f]{64})') { Falla "No pude leer el certificado de $nombre." }
    if ($Matches[1].ToLower() -ne $CertFijado) {
        Falla "La APK $nombre no esta firmada con la llave de RepMe (certificado $($Matches[1]))."
    }
    Info "Firma OK: $nombre"

    $apks[$abi] = [ordered]@{
        File   = $nombre
        Ruta   = $ruta
        Sha256 = (Get-FileHash $ruta -Algorithm SHA256).Hash.ToLower()
    }
}

# --- 5. VirusTotal (solo modo real) --------------------------------------------
function Analizar-VT([string]$ruta, [string]$sha) {
    Add-Type -AssemblyName System.Net.Http
    $clave = (Get-Content -Raw $ClaveVT).Trim()
    $cli = New-Object System.Net.Http.HttpClient
    $cli.Timeout = [TimeSpan]::FromMinutes(10)
    $cli.DefaultRequestHeaders.Add('x-apikey', $clave)
    $base = 'https://www.virustotal.com/api/v3'
    try {
        # Hace la peticion; ante 429 espera y reintenta. $crear devuelve un HttpRequestMessage nuevo.
        function Pedir([scriptblock]$crear) {
            for ($i = 0; $i -lt 10; $i++) {
                $req = & $crear
                $resp = $cli.SendAsync($req).GetAwaiter().GetResult()
                $cuerpo = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
                if ([int]$resp.StatusCode -eq 429) { Aviso 'VirusTotal: limite de peticiones (429), espero 60 s...'; Start-Sleep 60; continue }
                if (-not $resp.IsSuccessStatusCode) { Falla "VirusTotal respondio $([int]$resp.StatusCode): $cuerpo" }
                return ($cuerpo | ConvertFrom-Json)
            }
            Falla 'VirusTotal siguio devolviendo 429.'
        }

        $urlSubida = "$base/files"
        if ((Get-Item $ruta).Length -gt 32MB) {
            $u = Pedir { New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Get, "$base/files/upload_url") }
            $urlSubida = $u.data
        }
        Info "Subiendo a VirusTotal: $(Split-Path -Leaf $ruta)"
        $sub = Pedir {
            # Boundary sin comillas y Content-Disposition simple (sin filename*=utf-8''):
            # el front de VirusTotal rechaza con 400 lo que genera .NET por defecto.
            $bnd = [Guid]::NewGuid().ToString('N')
            $mp = New-Object System.Net.Http.MultipartFormDataContent($bnd)
            [void]$mp.Headers.Remove('Content-Type')
            [void]$mp.Headers.TryAddWithoutValidation('Content-Type', "multipart/form-data; boundary=$bnd")
            $fs = [IO.File]::OpenRead($ruta)
            $sc = New-Object System.Net.Http.StreamContent($fs)
            $sc.Headers.ContentType = New-Object System.Net.Http.Headers.MediaTypeHeaderValue('application/octet-stream')
            [void]$sc.Headers.TryAddWithoutValidation('Content-Disposition', "form-data; name=`"file`"; filename=`"$(Split-Path -Leaf $ruta)`"")
            $mp.Add($sc)
            $r = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, $urlSubida)
            $r.Content = $mp   # al desechar la peticion se cierra el stream
            $r
        }
        $id = $sub.data.id
        if (-not $id) { Falla 'VirusTotal no devolvio id de analisis.' }

        $limite = (Get-Date).AddMinutes(20)
        while ($true) {
            $an = Pedir { New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Get, "$base/analyses/$id") }
            if ($an.data.attributes.status -eq 'completed') { break }
            if ((Get-Date) -gt $limite) { Falla 'VirusTotal no termino el analisis en 20 minutos.' }
            Write-Host '  analizando...'
            Start-Sleep 20
        }
        $shaVT = "$($an.meta.file_info.sha256)".ToLower()
        if ($shaVT -ne $sha) { Falla "El sha256 que analizo VirusTotal ($shaVT) no coincide con el local ($sha)." }
        $s = $an.data.attributes.stats
        return @{
            Malicious  = [int]$s.malicious
            Suspicious = [int]$s.suspicious
            Engines    = [int]$s.malicious + [int]$s.suspicious + [int]$s.undetected + [int]$s.harmless
        }
    } finally { $cli.Dispose() }
}

$enlace = @{}
foreach ($abi in $Abis) { $enlace[$abi] = "https://www.virustotal.com/gui/file/$($apks[$abi].Sha256)" }
$engines = 0
if (-not $Prueba) {
    $motores = @()
    foreach ($abi in $Abis) {
        $r = Analizar-VT $apks[$abi].Ruta $apks[$abi].Sha256
        Info "VirusTotal $abi : malicious=$($r.Malicious) suspicious=$($r.Suspicious) motores=$($r.Engines)"
        if ($r.Malicious -gt 0 -or $r.Suspicious -gt 0) {
            Falla "VirusTotal marca $abi (malicious=$($r.Malicious), suspicious=$($r.Suspicious)). No se publica. Detalle: $($enlace[$abi])"
        }
        $motores += $r.Engines
    }
    $engines = ($motores | Measure-Object -Minimum).Minimum
}

# --- 6. Carpeta de salida ------------------------------------------------------
$out = Join-Path $Raiz 'smarttubemobile\build\release-out'
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Path $out | Out-Null

$apksJson = [ordered]@{}
foreach ($abi in $Abis) {
    $apksJson[$abi] = [ordered]@{ file = $apks[$abi].File; sha256 = $apks[$abi].Sha256 }
    Copy-Item $apks[$abi].Ruta (Join-Path $out $apks[$abi].File)
}
$update = [ordered]@{
    versionCode = $versionCode
    versionName = $versionName
    virusTotal  = [ordered]@{
        clean      = $true
        malicious  = 0
        suspicious = 0
        engines    = [int]$engines
        url        = $enlace['arm64-v8a']
    }
    apks        = $apksJson
}
# UTF-8 sin BOM: la app parsea el JSON y un BOM lo rompe.
$sinBom = New-Object Text.UTF8Encoding $false
$rutaJson = Join-Path $out 'update.json'
[IO.File]::WriteAllText($rutaJson, ($update | ConvertTo-Json -Depth 5), $sinBom)

if ($Prueba) {
    $cab = 'VirusTotal: (modo de prueba, sin analizar) — PRUEBA, no publicar'
} else {
    $cab = "VirusTotal: limpio (0/$engines) — [arm64-v8a]($($enlace['arm64-v8a'])) · [armeabi-v7a]($($enlace['armeabi-v7a']))"
}
$rutaNotas = Join-Path $out 'notas.md'
[IO.File]::WriteAllText($rutaNotas, ($cab + "`n`n" + $changelog + "`n"), $sinBom)

# --- 7. Publicacion ------------------------------------------------------------
$archivos = @()
foreach ($abi in $Abis) { $archivos += (Join-Path $out $apks[$abi].File) }
$archivos += $rutaJson
$ghArgs = @('release', 'create', $tag) + $archivos + @('--repo', $Repo, '--title', "RepMe $versionName", '--notes-file', $rutaNotas, '--latest')

if ($Prueba) {
    Info 'Modo de prueba: este comando NO se ejecuta:'
    Write-Host ('gh ' + (($ghArgs | ForEach-Object { if ($_ -match '\s') { '"' + $_ + '"' } else { $_ } }) -join ' '))
} else {
    Info "Publicando $tag ..."
    & gh @ghArgs
    if ($LASTEXITCODE -ne 0) { Falla "gh release create fallo (codigo $LASTEXITCODE)." }
}

Write-Host ''
Info '=== Resumen ==='
Write-Host "Version : $versionName (versionCode $versionCode)  tag $tag"
foreach ($abi in $Abis) { Write-Host "$abi : $($apks[$abi].Sha256)" }
Write-Host "Salida  : $out"
if ($Prueba) { Write-Host 'Modo de prueba: no se publico nada.' }
