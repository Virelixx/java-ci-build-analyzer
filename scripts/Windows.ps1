param(
    [ValidateSet('Start', 'Rules', 'Advanced', 'QueueDemo', 'Rebuild')]
    [string]$Mode = 'Start'
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root '.runtime'
$Tools = Join-Path $Runtime 'tools'
$Results = Join-Path $Root 'results'
$Jar = Join-Path $Root 'bin\build-analyzer.jar'
$Model = 'qwen2.5-coder:1.5b'
$OllamaUrl = 'http://127.0.0.1:11434'
$MavenVersion = '3.9.11'

function Invoke-Checked {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$Program exited with code $LASTEXITCODE."
    }
}

function Save-Download {
    param([string]$Url, [string]$Destination)
    $Part = "$Destination.part"
    Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile $Part
    Move-Item -LiteralPath $Part -Destination $Destination -Force
}

function Get-JavaHome {
    $Portable = Join-Path $Tools 'jdk'
    $Candidates = @($Portable)
    if ($env:JAVA_HOME) {
        $Candidates += $env:JAVA_HOME
    }
    $Java = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($Java) {
        $Candidates += Split-Path -Parent (Split-Path -Parent $Java.Source)
    }

    foreach ($HomePath in $Candidates) {
        $Executable = Join-Path $HomePath 'bin\java.exe'
        $Compiler = Join-Path $HomePath 'bin\javac.exe'
        if ((Test-Path -LiteralPath $Executable) -and (Test-Path -LiteralPath $Compiler)) {
            $Version = & $Executable --version | Select-Object -First 1
            if ($Version -match '^(?:openjdk|java) (\d+)' -and [int]$Matches[1] -ge 21) {
                return $HomePath
            }
        }
    }

    Write-Host 'Downloading Eclipse Temurin JDK 21 into the project folder...'
    $Metadata = Invoke-RestMethod 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse'
    $Package = @($Metadata)[0].binary.package
    if (!$Package.link -or !$Package.checksum) {
        throw 'Adoptium did not return a JDK download and checksum.'
    }
    $Archive = Join-Path $Tools 'temurin21.zip'
    Save-Download -Url $Package.link -Destination $Archive
    if ((Get-FileHash -LiteralPath $Archive -Algorithm SHA256).Hash -ne $Package.checksum) {
        throw 'The Java download checksum did not match. Close and rerun setup.'
    }
    $Stage = Join-Path $Tools ([Guid]::NewGuid().ToString())
    try {
        Expand-Archive -LiteralPath $Archive -DestinationPath $Stage
        $Extracted = Get-ChildItem -LiteralPath $Stage -Directory |
            Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\javac.exe') } |
            Select-Object -First 1
        if (!$Extracted) {
            throw 'The Java archive did not contain the expected compiler.'
        }
        if (Test-Path -LiteralPath $Portable) {
            $Backup = Join-Path $Tools ("jdk-backup-" + [Guid]::NewGuid().ToString())
            Move-Item -LiteralPath $Portable -Destination $Backup
        }
        Move-Item -LiteralPath $Extracted.FullName -Destination $Portable
        Remove-Item -LiteralPath $Archive
    } finally {
        if (Test-Path -LiteralPath $Stage) {
            Remove-Item -LiteralPath $Stage -Recurse -Force
        }
    }
    return $Portable
}

function Get-Maven {
    $Portable = Join-Path $Tools "apache-maven-$MavenVersion\bin\mvn.cmd"
    if (Test-Path -LiteralPath $Portable) {
        return $Portable
    }
    $Existing = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($Existing) {
        return $Existing.Source
    }
    Write-Host "Downloading Apache Maven $MavenVersion into the project folder..."
    $Url = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$MavenVersion/apache-maven-$MavenVersion-bin.zip"
    $Archive = Join-Path $Tools 'maven.zip'
    $Checksum = Join-Path $Tools 'maven.zip.sha512'
    Save-Download -Url $Url -Destination $Archive
    Save-Download -Url "$Url.sha512" -Destination $Checksum
    $Expected = ((Get-Content -LiteralPath $Checksum -Raw).Trim() -split '\s+')[0]
    if ((Get-FileHash -LiteralPath $Archive -Algorithm SHA512).Hash -ne $Expected) {
        throw 'The Maven download checksum did not match. Close and rerun setup.'
    }
    Expand-Archive -LiteralPath $Archive -DestinationPath $Tools -Force
    if (!(Test-Path -LiteralPath $Portable)) {
        throw 'The Maven archive did not contain the expected launcher.'
    }
    Remove-Item -LiteralPath $Archive, $Checksum
    return $Portable
}

function Find-Ollama {
    $Installed = Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'
    if (Test-Path -LiteralPath $Installed) {
        return $Installed
    }
    $Command = Get-Command ollama.exe -ErrorAction SilentlyContinue
    if ($Command) {
        return $Command.Source
    }
}

function Get-OllamaTags {
    try {
        return Invoke-RestMethod -Uri "$OllamaUrl/api/tags" -TimeoutSec 3
    } catch {
        return $null
    }
}

function Initialize-Ollama {
    $Executable = Find-Ollama
    if (!$Executable) {
        $Winget = Get-Command winget.exe -ErrorAction SilentlyContinue
        if ($Winget) {
            Write-Host 'Installing Ollama through Windows Package Manager...'
            & $Winget.Source install --id Ollama.Ollama --exact --source winget `
                --accept-package-agreements --accept-source-agreements --disable-interactivity
            $Executable = Find-Ollama
        }
        if (!$Executable) {
            Write-Host 'Opening the official Ollama installer. Finish it when prompted.'
            $Installer = Join-Path $Tools 'OllamaSetup.exe'
            Save-Download -Url 'https://ollama.com/download/OllamaSetup.exe' -Destination $Installer
            $Install = Start-Process -FilePath $Installer -PassThru -Wait
            if ($Install.ExitCode -ne 0) {
                throw "Ollama setup exited with code $($Install.ExitCode)."
            }
            $Executable = Find-Ollama
        }
    }
    if (!$Executable) {
        throw 'Ollama was not found. Start Ollama from the Windows Start menu, then rerun setup.'
    }

    $env:OLLAMA_HOST = '127.0.0.1:11434'
    $Tags = Get-OllamaTags
    if (!$Tags) {
        Start-Process -FilePath $Executable -ArgumentList 'serve' -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $Runtime 'ollama.out.log') `
            -RedirectStandardError (Join-Path $Runtime 'ollama.err.log') | Out-Null
        for ($Attempt = 0; $Attempt -lt 20 -and !$Tags; $Attempt++) {
            Start-Sleep -Seconds 2
            $Tags = Get-OllamaTags
        }
    }
    if (!$Tags) {
        throw 'Ollama did not answer on 127.0.0.1:11434. Open Ollama from Start or check .runtime\ollama.err.log.'
    }

    if (@($Tags.models | ForEach-Object { $_.name }) -notcontains $Model) {
        Write-Host "Downloading $Model for local AI (about 1 GB)..."
        Invoke-Checked -Program $Executable -Arguments @('pull', $Model)
    }
}

function Show-Report {
    param([string]$Path)
    Write-Host ""
    Write-Host "Report saved to $Path"
    Start-Process -FilePath notepad.exe -ArgumentList ('"' + $Path + '"')
}

function Invoke-QueueDemo {
    $Url = 'http://127.0.0.1:8091/api'
    try {
        $null = Invoke-RestMethod -Uri "$Url/health" -TimeoutSec 5
    } catch {
        throw 'Start START-ADVANCED.cmd and wait for the server to start, then rerun DEMO-QUEUE.cmd.'
    }
    $Case = Join-Path $Root 'examples\cases\test-failure'
    $LogPath = Join-Path $Case 'maven.log'
    $ReportName = 'TEST-OrderServiceTest.xml'
    $ReportPath = Join-Path (Join-Path $Case 'reports') $ReportName
    # Read plain strings. Windows PowerShell can serialize extra file metadata from Get-Content.
    $Payload = @{
        log = [System.IO.File]::ReadAllText($LogPath)
        reports = @(@{
            name = $ReportName
            xml = [System.IO.File]::ReadAllText($ReportPath)
        })
        useAi = $true
        model = $Model
    } | ConvertTo-Json -Depth 5 -Compress
    $Request = @{
        Method = 'Post'
        Uri = "$Url/jobs"
        Headers = @{ 'Idempotency-Key' = [Guid]::NewGuid().ToString() }
        ContentType = 'application/json; charset=utf-8'
        Body = [System.Text.Encoding]::UTF8.GetBytes($Payload)
        TimeoutSec = 15
    }
    try {
        $Job = Invoke-RestMethod @Request
        $Duplicate = Invoke-RestMethod @Request
    } catch {
        throw "Queue submission failed at $($Request.Uri). $($_.Exception.Message)"
    }
    if ($Job.id -ne $Duplicate.id -or $Duplicate.created) {
        throw 'Two identical submissions unexpectedly produced different queue entries.'
    }
    Write-Host "Two submissions with the same key returned job $($Job.id)."
    $Previous = ''
    for ($Attempt = 0; $Attempt -lt 210; $Attempt++) {
        $Result = Invoke-RestMethod -Uri "$Url/jobs/$($Job.id)" -TimeoutSec 5
        $Progress = "$($Result.state) (attempt $($Result.attempts))"
        if ($Progress -ne $Previous) {
            Write-Host $Progress
            $Previous = $Progress
        }
        if ($Result.state -in @('DONE', 'FAILED')) {
            $Output = Join-Path $Results 'queue-demo.json'
            $Result | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $Output -Encoding UTF8
            Show-Report $Output
            if ($Result.state -eq 'FAILED') {
                throw $Result.lastError
            }
            return
        }
        Start-Sleep -Seconds 2
    }
    throw "The job is still pending. Check $Url/jobs/$($Job.id)."
}

try {
    New-Item -ItemType Directory -Path $Tools, $Results -Force | Out-Null
    Set-Location -LiteralPath $Root
    if ($Mode -eq 'QueueDemo') {
        Invoke-QueueDemo
        exit 0
    }

    Write-Host 'Java CI Build Analyzer'
    $env:JAVA_HOME = Get-JavaHome
    $JavaExe = Join-Path $env:JAVA_HOME 'bin\java.exe'
    $env:Path = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:Path

    if ($Mode -in @('Start', 'Rebuild')) {
        $Maven = Get-Maven
    }
    if ($Mode -eq 'Rebuild') {
        Invoke-Checked -Program $Maven -Arguments @('-B', 'verify')
        Copy-Item -LiteralPath (Join-Path $Root 'target\build-analyzer.jar') -Destination $Jar -Force
        Write-Host "Rebuilt $Jar"
        exit 0
    }
    if (!(Test-Path -LiteralPath $Jar)) {
        throw 'The compiled analyzer was not found. Extract the entire ZIP or use REBUILD.cmd.'
    }
    if ($Mode -in @('Start', 'Advanced')) {
        Initialize-Ollama
    }
    if ($Mode -eq 'Advanced') {
        Write-Host 'Starting the server at http://127.0.0.1:8091. Run DEMO-QUEUE.cmd in a second window.'
        Invoke-Checked -Program $JavaExe -Arguments @('-jar', $Jar, 'server')
        exit 0
    }
    $Case = Join-Path $Root 'examples\cases\test-failure'
    $Output = Join-Path $Results 'demo-report.md'
    $Arguments = @('-jar', $Jar, 'analyze', '--log', (Join-Path $Case 'maven.log'),
        '--reports', (Join-Path $Case 'reports'), '--out', $Output)
    if ($Mode -eq 'Start') {
        Write-Host 'Running the sample failure with local AI. First inference can take a minute or two.'
        $Arguments += @('--ai', '--model', $Model)
    }
    Invoke-Checked -Program $JavaExe -Arguments $Arguments
    Show-Report $Output
    exit 0
} catch {
    Write-Host ""
    Write-Host $_.Exception.Message -ForegroundColor Red
    Write-Host 'You can rerun setup. Installed tools and downloaded models are reused.'
    exit 1
}
