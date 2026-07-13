param(
    [string]$OutDir = "build\help-word-data\positive",
    [int]$RepeatsPerPhrase = 12
)

$ErrorActionPreference = "Stop"

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

$helpHe = -join ([char[]](0x05D4, 0x05E6, 0x05D9, 0x05DC, 0x05D5))
$helpMeHe = -join ([char[]](0x05D4, 0x05E6, 0x05D9, 0x05DC, 0x05D5, 0x0020, 0x05D0, 0x05D5, 0x05EA, 0x05D9))

$phrases = @(
    @{
        Label = "help_he"
        Text = $helpHe
        HebrewSpeech = @($helpHe)
        FallbackSpeech = @("hatzilu", "hatsilu", "ha tzi lu", "ha tsi lu")
    },
    @{
        Label = "help_he"
        Text = $helpMeHe
        HebrewSpeech = @($helpMeHe)
        FallbackSpeech = @("hatzilu oti", "hatsilu oti", "ha tzi lu oti", "ha tsi lu oti")
    },
    @{
        Label = "help_en"
        Text = "help"
        HebrewSpeech = @("help")
        FallbackSpeech = @("help")
    },
    @{
        Label = "help_en"
        Text = "help me"
        HebrewSpeech = @("help me")
        FallbackSpeech = @("help me")
    }
)

$voice = New-Object -ComObject SAPI.SpVoice
$voices = @($voice.GetVoices())
$streamFormat = New-Object -ComObject SAPI.SpAudioFormat
$streamFormat.Type = 22 # 16kHz 16-bit mono

function Voice-SupportsHebrew($VoiceToken) {
    try {
        $language = $VoiceToken.GetAttribute("Language")
        return $language -match "(?i)40d"
    } catch {
        return $false
    }
}

$manifest = Join-Path (Split-Path $OutDir -Parent) "positive_manifest.csv"
"path,label,text,speech_text,voice,language,rate,volume" | Set-Content -LiteralPath $manifest -Encoding UTF8

$index = 0
$failed = 0
foreach ($phrase in $phrases) {
    foreach ($v in $voices) {
        $voice.Voice = $v
        $language = ""
        try { $language = $v.GetAttribute("Language") } catch { $language = "" }
        $speechTexts = if (Voice-SupportsHebrew $v) { $phrase.HebrewSpeech + $phrase.FallbackSpeech } else { $phrase.FallbackSpeech }
        foreach ($speechText in $speechTexts) {
            for ($i = 0; $i -lt $RepeatsPerPhrase; $i++) {
                $index++
                $rate = -2 + ($i % 5)
                $volume = 80 + (($i * 7) % 21)
                $voice.Rate = $rate
                $voice.Volume = $volume
                $safeLabel = $phrase.Label
                $file = Join-Path $OutDir ("{0}_{1:D4}.wav" -f $safeLabel, $index)

                if (Test-Path -LiteralPath $file) {
                    Remove-Item -LiteralPath $file -Force
                }

                $fileStream = $null
                try {
                    $fileStream = New-Object -ComObject SAPI.SpFileStream
                    $fileStream.Format = $streamFormat
                    $fileStream.Open($file, 3, $false)
                    $voice.AudioOutputStream = $fileStream
                    [void]$voice.Speak($speechText, 0)
                } catch {
                    $failed++
                    Write-Warning "Failed TTS sample label=$($phrase.Label) speech='$speechText': $($_.Exception.Message)"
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

                $voiceName = $v.GetDescription().Replace('"', "'")
                $safeText = $phrase.Text.Replace('"', "'")
                $safeSpeechText = $speechText.Replace('"', "'")
                '"{0}","{1}","{2}","{3}","{4}","{5}",{6},{7}' -f $file, $phrase.Label, $safeText, $safeSpeechText, $voiceName, $language, $rate, $volume |
                    Add-Content -LiteralPath $manifest -Encoding UTF8
            }
        }
    }
}

Write-Host "Generated positive samples under $OutDir"
Write-Host "Manifest: $manifest"
if ($failed -gt 0) {
    Write-Warning "Failed samples: $failed"
}
