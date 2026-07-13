param(
    [string]$OutDir = "build\help-word-data\negative\normal_speech",
    [int]$RepeatsPerPhrase = 4
)

$ErrorActionPreference = "Stop"

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Voice-SupportsHebrew($VoiceToken) {
    try {
        $language = $VoiceToken.GetAttribute("Language")
        return $language -match "(?i)40d"
    } catch {
        return $false
    }
}

$heHowAreYou = -join ([char[]](0x05DE,0x05D4,0x0020,0x05E9,0x05DC,0x05D5,0x05DE,0x05DA))
$heEverythingOk = -join ([char[]](0x05D4,0x05DB,0x05DC,0x0020,0x05D1,0x05E1,0x05D3,0x05E8))
$heCallMe = -join ([char[]](0x05EA,0x05EA,0x05E7,0x05E9,0x05E8,0x0020,0x05D0,0x05DC,0x05D9))
$heIAmHome = -join ([char[]](0x05D0,0x05E0,0x05D9,0x0020,0x05D1,0x05D1,0x05D9,0x05EA))

$phraseGroups = @(
    @{ Hebrew = @($heHowAreYou); Fallback = @("ma shlomcha", "ma shlomech") },
    @{ Hebrew = @($heEverythingOk); Fallback = @("hakol beseder", "ani beseder") },
    @{ Hebrew = @($heCallMe); Fallback = @("titkasher elai", "call me later") },
    @{ Hebrew = @($heIAmHome); Fallback = @("ani babayit", "I am at home") },
    @{ Hebrew = @("good morning"); Fallback = @("good morning") },
    @{ Hebrew = @("where is the remote"); Fallback = @("where is the remote") },
    @{ Hebrew = @("please call me later"); Fallback = @("please call me later") },
    @{ Hebrew = @("turn on the light"); Fallback = @("turn on the light") },
    @{ Hebrew = @("everything is okay"); Fallback = @("everything is okay") },
    @{ Hebrew = @("hats off"); Fallback = @("hats off") },
    @{ Hebrew = @("hot tea"); Fallback = @("hot tea") },
    @{ Hebrew = @("see you later"); Fallback = @("see you later") },
    @{ Hebrew = @("I see you"); Fallback = @("I see you") },
    @{ Hebrew = @("that's enough"); Fallback = @("that's enough") },
    @{ Hebrew = @("has he left"); Fallback = @("has he left") },
    @{ Hebrew = @("she loves you"); Fallback = @("she loves you") },
    @{ Hebrew = @("haifa road"); Fallback = @("haifa road") },
    @{ Hebrew = @("ha tziur yafe"); Fallback = @("ha tziur yafe") },
    @{ Hebrew = @("ha tzilum tov"); Fallback = @("ha tzilum tov") },
    @{ Hebrew = @("tziur sheli"); Fallback = @("tziur sheli") }
)

$voice = New-Object -ComObject SAPI.SpVoice
$voices = @($voice.GetVoices())
$streamFormat = New-Object -ComObject SAPI.SpAudioFormat
$streamFormat.Type = 22 # 22kHz 16-bit mono. Training resamples to 16kHz.

$index = 0
$failed = 0
foreach ($group in $phraseGroups) {
    foreach ($v in $voices) {
        $voice.Voice = $v
        $phrases = if (Voice-SupportsHebrew $v) { $group.Hebrew + $group.Fallback } else { $group.Fallback }
        foreach ($phrase in $phrases) {
            for ($i = 0; $i -lt $RepeatsPerPhrase; $i++) {
                $index++
                $voice.Rate = -2 + ($i % 5)
                $voice.Volume = 70 + (($i * 11) % 28)
                $file = Join-Path $OutDir ("normal_tts_{0:D4}.wav" -f $index)

                if (Test-Path -LiteralPath $file) {
                    Remove-Item -LiteralPath $file -Force
                }

                $fileStream = $null
                try {
                    $fileStream = New-Object -ComObject SAPI.SpFileStream
                    $fileStream.Format = $streamFormat
                    $fileStream.Open($file, 3, $false)
                    $voice.AudioOutputStream = $fileStream
                    [void]$voice.Speak($phrase, 0)
                } catch {
                    $failed++
                    Write-Warning "Failed negative TTS sample phrase='$phrase': $($_.Exception.Message)"
                    if (Test-Path -LiteralPath $file) {
                        Remove-Item -LiteralPath $file -Force
                    }
                    continue
                } finally {
                    try { $voice.AudioOutputStream = $null } catch { }
                    if ($fileStream -ne $null) {
                        try { $fileStream.Close() } catch { }
                    }
                }
            }
        }
    }
}

Write-Host "Generated negative TTS samples under $OutDir"
if ($failed -gt 0) {
    Write-Warning "Failed samples: $failed"
}
