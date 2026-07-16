# ארכיטקטורת “הצילו” 3.0.7

האפליקציה היא יישום Android שהאזנתו וזיהויו מקומיים וללא שמירת שמע. מתקין מבצע הגדרה חד־פעמית, בוחר את האפליקציה כעוזר הדיגיטלי ומגדיר אנשי קשר. שירות העוזר שנבחר הוא עוגן ההאזנה וההתאוששות החוקי של Android. שומר ענן אופציונלי מקבל דופק טכני מצומצם ושולח פוש התאוששות כאשר הדופק נעלם; הוא אינו מקבל שמע, מיקום או אנשי קשר.

## צינור ההאזנה

```text
SosVoiceInteractionService (microphone foreground owner)
-> ListeningController -> AudioRecord (16 kHz mono PCM16)
-> AudioFrameBuffer -> KeywordDetector -> DetectionGate
-> EmergencyActionCoordinator
```

- `SosVoiceInteractionService` מחזיק ישירות את התראת ה־foreground ואת חיי ההאזנה. אין שירות מיקרופון שני.
- `ListeningController` הוא הבעלים היחיד של `AudioRecord`, לולאת הקריאה ו־wake lock.
- פקודות start/stop/setup הן idempotent; Mutex ו־generation מונעים recorder כפול.
- `AudioRecordingCallback` מסמן כאשר Android משתיק את לקוח המיקרופון בגלל שיחה או שימוש אחר.
- אין SpeechRecognizer, Audio Focus, תמלול, קובצי שמע או שינוי עוצמה.
- כשל מיקרופון מפעיל backoff של 1, 2, 5, 10 ו־30 שניות.

## התאוששות

```text
Android binds selected VoiceInteractionService -> onReady -> foreground + listener

watchdog/boot probe -> health check only
    healthy -> optional in-process controller check
    inactive -> persistent silent recovery notification
                  -> one tap -> visible RecoveryActivity
                  -> start/resume assistant FGS -> verify fresh audio frame
```

- `BootStateReceiver` וה־watchdog אינם מפעילים שירות מיקרופון.
- ההתראה “הגנת הצילו הופסקה” משתמשת בפעולת משתמש מפורשת כדי לבקש חידוש חוקי ב־Android 14 ומעלה.
- Force Stop ידני אינו ניתן לעקיפה ומחייב אינטראקציה של המשתמש.
- Xiaomi/יצרנים אחרים עדיין עשויים לדחות Alarm או להרוג תהליך; אין הבטחת OEM ללא בדיקת מכשיר.

## שומר הענן

```text
listener health -> HTTPS heartbeat every ~60s -> Cloud Guardian
missing/invalid heartbeat -> Cloudflare Cron + D1 cooldown -> high-priority FCM data message
FCM service -> visible recovery notification -> automatic VIS resume when permitted
                                             -> one-tap RecoveryActivity fallback
```

- הרכיב אופציונלי ודורש הסכמה מפורשת. כשל רשת או שרת אינו עוצר את ההאזנה המקומית.
- פיילוט השרת משתמש ב־Cloudflare Workers Free, ב־D1 Free וב־Firebase Cloud Messaging ללא חיוב; אין צורך בחשבון חיוב. חריגה ממכסת החינם משביתה זמנית את גיבוי הענן ואינה מפסיקה את ההגנה המקומית.
- דופק של דקה צורך כ־1,440 בקשות ליום למכשיר, ולכן המסלול החינמי מתאים לבדיקות ולבטא קטנה ולא לפריסה עולמית ללא תוכנית קיבולת.
- הרישום משתמש ב־Firebase Installation ID ובסוד אקראי שמוצפן ב־Android Keystore; בשרת נשמר hash בלבד.
- השרת מקבל גיל frame וגיל detector heartbeat, לא frame, שמע או תמלול.
- רישום שנכשל בגלל חוסר אינטרנט ננסה שוב בקצב מוגבל; פוש recovery אינו יוצר AudioRecord נוסף.
- Force Stop ידני חוסם מסירת FCM עד שהמשתמש מפעיל שוב את האפליקציה. אין אפשרות חוקית לעקוף זאת.

## צינור החירום

```text
Detected -> waiting for visible-session confirmation
    session confirmed -> Countdown(30s) -> Cancelled | Escalating
    session missing  -> notification/manual actions, no automatic escalation

Escalating -> SMS all -> 3 local pulses -> call primary
           -> optional one-time location SMS
           -> Completed only with verified SMS sent parts + observed call start
           -> otherwise PartialFailure
```

- כל incident נשמר לפני פעולות חיצוניות ומסלים פעם אחת בלבד.
- כל חלק SMS מקבל PendingIntent ייחודי; callbacks כפולים נספרים idempotently.
- “בקשת שיחה נמסרה” ו“מצב שיחה OFFHOOK נצפה” הם מצבים נפרדים.
- מיקום נאסף פעם אחת בהסכמה, נשמר בזיכרון בלבד ואינו יוצר מעקב.

## אמת תפעולית

מצב ירוק מחייב את כל התנאים הבאים:

- האפליקציה נבחרה כעוזר.
- runtime של העוזר מחובר בפועל.
- Foreground Service של העוזר פעיל.
- הרשאת המיקרופון קיימת והלקוח אינו מסומן כ־silenced.
- התקבל frame תקין בדקה האחרונה.
- detector מאותחל ומסלול החירום מוגדר.

## בידוד תהליכים

```text
:ui          MainActivity + RecoveryActivity
default      VoiceInteractionService + listener + detector + emergency actions
:assistant   native VoiceInteractionSession בלבד
```

מסך החירום משתמש ב־Android Views פשוטים במקום Compose בתהליך העוזר. כל תהליך מתקין uncaught-exception logger ששומר סוג שגיאה ו־stack trace מקוצר ללא שמע וללא מספרי טלפון מלאים.
