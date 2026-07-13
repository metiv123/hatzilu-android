# M0 — דוח ביקורת המימוש הישן

הביקורת בוצעה על `fix/continuous-mic-deep-repair` לפני יצירת tag הארכיון `archive-before-clean-sos-rebuild`.

## מפת הפרויקט הישן

- `apktool_out/` — Manifest ומשאבי/Smali overlay מעל APK קיים.
- `patch_src/` — מחלקות Java שמקומפלות ל־DEX נוסף ומוזרקות ל־APK.
- `tools/build-patch-apk.ps1` — decode, overlay, D8, חתימה ויצירת APK.
- `tools/help-word-model/` — יצירת דוגמאות סינתטיות, אימון והערכת TFLite.

## ממצאים

| מיקום | תפקיד | מוזיקה/צליל | יציבות | החלטה |
|---|---|---|---|---|
| `EmergencyGuardService.smali:1613-1712,1853-1918` | מסלול SpeechRecognizer ישן | עלול לצפצף ולהפריע למוזיקה | לולאות start/stop | להסיר; הקוד אמנם בלתי־נגיש כיום בגלל return מוקדם ב־1836–1838 |
| `VoiceTestActivity.java:124-192,365-376` | בדיקת תמלול ידנית | עלולה להשמיע חיווי מערכת | מפעילה מחדש recognizer | להסיר |
| `QuietVoiceGate.java:126-162` | AudioRecord והזנת PCM למודל | אינו מבקש Audio Focus | `read <= 0` אינו משחרר recorder | לשכתב |
| `QuietVoiceGate.java:75-109` | start/stop סטטי | שקט | stop/start מהיר יכול להשאיר שתי לולאות עם דגל משותף | לשכתב |
| `QuietVoiceGate.java:194-278` | יצירת AudioRecord | שקט, VOICE_RECOGNITION | אין backoff מסודר וסנכרון ownership מלא | לשכתב |
| `VoiceAudioArchive.java:32-84,135-320` | ring והקלטת WAV | ללא צליל | שומר עד 48MB/3 שעות | להסיר |
| `QuietVoiceGate.java:146,341` | הזרמת PCM ושמירת קליפ | ללא צליל | הפרת פרטיות מפורשת | להסיר |
| `VoiceCaptureService.java:82-139` | FGS microphone והתראה שקטה | אינו משנה מוזיקה | בסיס שימושי אך תלוי singleton סטטי | לשכתב |
| `BootReceiver.smali:46-58` | קורא `ResilienceStarter.restore` | ללא צליל | עלול להפעיל watchdog; אינו פתרון Android 14 | להחליף ב־receiver מתעד בלבד |
| `ResilienceStarter.java:73-134,240-260` | שחזור ושעון watchdog | התראה שקטה | לא מחזיר מיקרופון אוטומטית לאחר boot ב־Android חדש | להסיר |
| `SystemHealthAgent.java:43-69` | health | ללא צליל | מציג פעיל לפי קיום Service, לא לפי frames | לשכתב |
| `HelpWordDetector.java:82-88,320-379` | TFLite מקומי שמקבל PCM | שקט וללא רשת | ניתן לעטיפה | לשמור רעיון ומודל; לשכתב API |
| `LifeCheckReceiver.java:142-148` | ערוץ בדיקת חיים | vibration פעיל | מחוץ לגרסה החדשה | להסיר |
| `EmergencyCore.java:287-296` | שינוי mode/speaker בעת שיחה | עלול להפסיק מוזיקה | מחוץ למסלול ההאזנה | להסיר; Telecom ינהל שיחה |

## איכות המודל

המודל הקיים מקבל ישירות 16,000 דגימות PCM ומסווג `help_he`, `help_en`, `negative`, ולכן ניתן לעטוף אותו ב־`KeywordDetector`. אין הרשאת Internet ואין שליחת שמע. עם זאת, 69 הדוגמאות החיוביות ו־240 השליליות הן בעיקר סינתטיות, והערכת הדיוק רצה על אותם קובצי מקור ששימשו לאימון לאחר augmentations. הנתונים אינם הוכחת דיוק בשטח.

## מסקנה

ניתן לשמר את נכס המודל, כלי האימון וחלק מרעיונות הדיאגנוסטיקה. יש לבנות מחדש את פרויקט Android, ownership המיקרופון, lifecycle, health, הצגת ההתרעה, האבטחה וההתקנה. אין להמשיך להזריק תיקונים ל־APK מפורק.
