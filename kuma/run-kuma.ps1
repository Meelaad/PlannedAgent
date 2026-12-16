# Runs preflight.py, the official evaluation or a rerun of a saved Case in the java-agent-eval:course image and saves the console output.
# The keys are read from the Windows user environment (GEMINI_API_KEY, KUMA_API_KEY) and only their names go to Docker.
param(
    [Parameter(Mandatory)] [ValidateSet('preflight', 'evaluate', 'rerun', 'strategies')] [string] $Mode,
    [Parameter(Mandatory)] [string] $Log,
    [string] $Inputs,
    [int] $MaxSteps = 3,
    [string] $CaseFile,
    [string] $Image = 'java-agent-eval:course'
)
$ErrorActionPreference = 'Stop'
$results = Join-Path $PSScriptRoot 'results'
$logDir = Join-Path $PSScriptRoot '..\docs\stage3\logs'
New-Item -ItemType Directory -Force -Path $results, $logDir | Out-Null
$logFile = Join-Path $logDir $Log
if (-not $env:GEMINI_API_KEY) { $env:GEMINI_API_KEY = [Environment]::GetEnvironmentVariable('GEMINI_API_KEY', 'User') }
if (-not $env:GEMINI_API_KEY) { throw 'GEMINI_API_KEY is not set' }
$env:PLANNER_LLM = 'gemini'
$mount = "type=bind,source=$($results.Replace('\', '/')),target=/results"
$dockerArgs = @('run', '--rm', '-e', 'GEMINI_API_KEY', '-e', 'PLANNER_LLM', '--mount', $mount)
if ($Mode -ne 'preflight') {
    if (-not $env:KUMA_API_KEY) { $env:KUMA_API_KEY = [Environment]::GetEnvironmentVariable('KUMA_API_KEY', 'User') }
    if (-not $env:KUMA_API_KEY) { throw 'KUMA_API_KEY is not set' }
}
switch ($Mode) {
    'preflight' {
        $env:PREFLIGHT_INPUTS = $Inputs
        $dockerArgs += @('-e', 'PREFLIGHT_INPUTS', $Image, 'python', 'preflight.py')
    }
    'evaluate' {
        $env:KUMA_MAX_STEPS = "$MaxSteps"
        $dockerArgs += @('-e', 'KUMA_API_KEY', '-e', 'KUMA_MAX_STEPS', $Image)
    }
    'rerun' {
        $script = "type=bind,source=$((Join-Path $PSScriptRoot 'rerun_saved_case.py').Replace('\', '/')),target=/lesson/rerun_saved_case.py,readonly"
        $dockerArgs += @('-e', 'KUMA_API_KEY', '--mount', $script, $Image, 'python', 'rerun_saved_case.py', $CaseFile)
    }
    'strategies' {
        $dockerArgs = @('run', '--rm', '-e', 'KUMA_API_KEY', '--mount', $mount, 'java-agent-eval:course',
            'kuma', 'strategies', 'list', '--output', '/results/catalog.json')
    }
}
$start = Get-Date
"# $Mode started $($start.ToString('yyyy-MM-dd HH:mm:ss'))" | Out-File $logFile -Encoding utf8
"# docker $($dockerArgs -join ' ')" | Out-File $logFile -Append -Encoding utf8
if ($Mode -eq 'preflight') { "# PREFLIGHT_INPUTS=$Inputs" | Out-File $logFile -Append -Encoding utf8 }
if ($Mode -eq 'evaluate') { "# KUMA_MAX_STEPS=$MaxSteps" | Out-File $logFile -Append -Encoding utf8 }
if ($Mode -eq 'rerun') { "# saved Case $CaseFile" | Out-File $logFile -Append -Encoding utf8 }
$ErrorActionPreference = 'Continue'
& docker @dockerArgs 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath $logFile -Append
$code = $LASTEXITCODE
"# exit $code after $([int]((Get-Date) - $start).TotalSeconds)s" | Tee-Object -FilePath $logFile -Append
Remove-Item Env:KUMA_API_KEY -ErrorAction SilentlyContinue
