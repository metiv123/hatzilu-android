# ארכיטקטורת “הצילו” 3.0

האפליקציה היא יישום Android מקומי, ללא שרת וללא העלאת שמע. מתקין מבצע אשף חד־פעמי, בוחר את האפליקציה כעוזר הדיגיטלי ומגדיר אנשי קשר. לאחר מכן `SosVoiceInteractionService` מחזיר את `ListeningForegroundService` לפעולה, כולל לאחר אתחול, בהתאם לחריג הרשמי של Android עבור ספק Voice Interaction נבחר.

## צינור ההאזנה

```text
VoiceInteractionService -> ListeningForegroundService -> ListeningController
-> AudioRecord (16 kHz mono PCM16) -> AudioFrameBuffer
-> KeywordDetector -> DetectionGate -> EmergencyActionCoordinator
```

- `ListeningController` הוא הבעלים היחיד של `AudioRecord`, לולאת הקריאה ו־wake lock.
- אין SpeechRecognizer, Audio Focus, תמלול, קובצי שמע או הרשאת Internet.
- מנוע הזיהוי מקבל חלונות PCM של שנייה כל 500ms. שתי תוצאות סמוכות נדרשות לזיהוי.
- כשל מיקרופון משחרר את המשאב ומפעיל backoff של 1, 2, 5, 10 ו־30 שניות.

## צינור החירום

```text
Detected -> Countdown(30s) -> Cancelled | Escalating
Escalating -> SMS all -> 3 local alarm pulses -> call primary
           -> optional one-time location SMS -> Completed | PartialFailure
```

האזנה וזיהוי שקטים לחלוטין. רק הסלמת חירום משמיעה את שלושת הפולסים. מספרי טלפון מוצפנים באמצעות מפתח AES-GCM ב־Android Keystore. מיקום נאסף חד־פעמית בהסכמה ואינו נשמר.

## אמת תפעולית

מצב ירוק מחייב עוזר פעיל, הרשאות מלאות, שירות פעיל, frame מהדקה האחרונה, detector מאותחל ומסלול חירום תקין. Force Stop, הרשאות שנשללו או החלפת העוזר מוצגים כאדום. אין הבטחה לשרידות או דיוק על OEM מסוים ללא בדיקות מכשיר אמיתי.

## בידוד תהליכים והתאוששות ב־3.0.5

```text
:ui          MainActivity בלבד
default      VoiceInteractionService + microphone FGS + detector + emergency actions
:assistant   VoiceInteractionSession בלבד
```

- ניקוי רשימת היישומים מסיר את תהליך הממשק ואינו אמור להסיר את תהליך ההגנה.
- הגדרות ואירועים משתמשים ב־MultiProcess DataStore; הממשק אינו יוצר controller או מסלול חירום נוסף.
- ספק תוכן פרטי מעביר לממשק רק סטטוס, timestamps ומצב בדיקות. הוא אינו מעביר שמע.
- `VoiceInteractionService.onReady()` נשאר עוגן ההתאוששות הרשמי לאחר אתחול.
- `BootStateReceiver` אינו מפעיל מיקרופון. הוא מתזמן בדיקת בריאות בלבד; אם Android לא החזיר את העוזר, מוצגת התראת תקלה שקטה.
- watchdog לא מדויק משמש כגיבוי לאחר הסרת משימה או הריגת תהליך. Android/Xiaomi רשאים לדחות אותו, ולכן אין לו הבטחת זמן של 15 שניות.
- Force Stop ממשיך לחייב פתיחה ידנית, בהתאם למגבלות Android.
