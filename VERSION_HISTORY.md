# היסטוריית גרסאות - Matzuka

## Hatzilu 3.0.7 — 2026-07-13

- נוסף שומר ענן אופציונלי עם heartbeat טכני מצומצם ופוש FCM בעדיפות גבוהה כאשר ההאזנה אינה מדווחת.
- פוש התאוששות מנסה חידוש אוטומטי חוקי דרך העוזר הדיגיטלי ומשאיר תמיד לחצן התאוששות אחד אם Android חוסם את ההפעלה.
- הרישום וה־heartbeat מתאוששים אוטומטית לאחר חזרת אינטרנט; cooldown בשרת מונע הצפת פושים.
- אין שליחת שמע, מיקום, אנשי קשר או מספרי טלפון לענן.
- המודל הקולי לא השתנה בגרסה זו.

## Hatzilu 3.0.6 — 2026-07-13

- `SosVoiceInteractionService` הפך לבעלים הישיר של ה־microphone foreground runtime.
- הוסר `ListeningForegroundService` הנפרד שנכשל בהתאוששות רקע עם `SecurityException` ב־Android 15/Xiaomi.
- watchdog ו־BootReceiver בודקים בריאות בלבד ומציגים התאוששות בלחיצה אחת.
- ספירת החירום דורשת אישור שמסך ה־Session הוצג.
- נוספו callbacks מדויקים לחלקי SMS, תצפית על התחלת שיחה, זיהוי מיקרופון מושתק ולוגי קריסה עם stack trace.
- מסך ה־Session הוחלף ב־Android Views פשוטים כדי לצמצם קריסות בתהליך `:assistant`.

החלקים הבאים במסמך מתארים את קוד ה־APK הישן שנשמר כ־legacy ואינם מייצגים את ארכיטקטורת 3.0.7.

המאגר הזה נוצר מתוך APK קיים, בלי פרויקט Android המקורי. לכן התיקונים נשמרים כקבצי patch Java, שינויים ממוקדים ב-smali/resources, ו-APKים חתומים מוכנים להתקנה.

## באיזו גרסה להשתמש?

### מומלץ כרגע: v0.8.5

קובץ התקנה:

`dist/matzuka-v0.8.5-voice-false-positive-guard-debug-signed.apk`

עיקרי v0.8.5:

- `help_en` ברקע הוא אבחוני בלבד ולא מפעיל מצוקה, בגלל false positives שעלו בבדיקת שטח.
- טריגר שמע בעברית דורש confidence `0.94`, מרווח של `0.25` מול `negative`, וארבע התאמות רצופות.
- cooldown אחרי מצוקה קולית הוא חמש דקות, כדי שטעות אחת לא תגרור התרעות חוזרות.
- המודל לא רץ רק בגלל שמוזיקה פעילה; הוא רץ רק כשיש קול/רעש מספיק פעיל לפי AudioRecord.
- לוג `local model top` כולל עכשיו `negative`, `margin`, ו-`reason`, כדי להבין למה חלון שמע לא הפעיל מצוקה.

### גרסה קודמת: v0.8.4

קובץ התקנה:

`dist/matzuka-v0.8.4-continuous-mic-archive-debug-signed.apk`

עיקרי v0.8.4:

- `QuietVoiceGate` משתמש עכשיו בנתיב רקע רציף אחד של `AudioRecord`.
- `SpeechRecognizer` הוסר מנתיב הרקע של `QuietVoiceGate`, כדי למנוע פתיחה/סגירה חוזרת של זיהוי דיבור.
- `VoiceRuntimeStats` מתעד סוללה, זמן ריצה, הרצות מודל, פתיחות מיקרופון, שגיאות קריאה, השתקת Android, מדד CPU מקורב ואחסון.
- `VoiceAudioArchive` מוסיף אבחון WAV מחזורי בסגנון מצלמת רכב, כבוי כברירת מחדל, עם ring buffer בזיכרון, מקטעים של 60 שניות, מחיקת ישנים ותקרת 48MB.
- `BootReceiver` מאזין גם ל-`USER_PRESENT`, כדי לנסות להחזיר את ה-Guard אחרי פתיחת הטלפון.
- `work-agent.ps1` ו-`matzuka-doctor.ps1` בודקים שנתיב הרקע לא פותח `SpeechRecognizer` ושקיימים מדדי מיקרופון רציף/אחסון.

זו גרסת תיקון אחרי v0.8.0:

- `android:extractNativeLibs="true"` ב-manifest, כדי שקובצי LiteRT native יחולצו בהתקנה וה-APK יותקן על מכשירים כמו Redmi/HyperOS.
- `matzuka-doctor.ps1` מעיר את המסך לפני בדיקות UI, מפעיל את האפליקציה דרך `SimpleMainActivity`, ובודק קריסות logcat רק אם הן שייכות לחבילה.
- `work-agent.ps1` בודק שתיקון native extract ושיפורי Doctor קיימים לפני שמסמנים את העבודה כתקינה.

הערות v0.8.0:

- לוג `SpeechRecognizer fallback disabled` ב-`QuietVoiceGate` קיבל throttle של 30 שניות, כדי לא להציף logcat בזמן דיבור/רעש כשהזיהוי עובד במודל מקומי בלבד.
- `work-agent.ps1` בודק שה-throttle קיים.
- `matzuka-doctor.ps1` תומך כעת ב-`-ExerciseReboot`: reboot אמיתי, המתנה ל-`sys.boot_completed`, ואז אימות ש-`EmergencyGuardService` חזר.
- `matzuka-doctor.ps1` מחזק גם את `-ExerciseWatchdog`: עצירת שירות רכה, הפעלת receiver, ואימות שה-Guard חזר.
- `matzuka-doctor.ps1` תומך כעת ב-`-ExerciseLifeCheck`: הפעלת `ACTION_LIFE_CHECK`, אימות שהמסך המלא עלה, שה-foreground service וההתראה פעילים, ושאזעקת missed מתוזמנת.
- `matzuka-doctor.ps1` תומך כעת ב-`-ExerciseVoiceProbe`: חלון בדיקה מתוזמן לזיהוי `הצילו/help`, איסוף `MatzukaVoiceGate` מ-logcat, ואימות שמסך מצוקה נפתח אחרי זיהוי.
- `work-agent.ps1` בודק שהתרגיל הזה קיים ב-Doctor לפני שמסמנים את העבודה כתקינה.
- `work-agent.ps1` בודק שההאזנה השקטה משתמשת ב-`VOICE_RECOGNITION` ולא קוראת ל-`requestAudioFocus`, כדי לצמצם סיכון לעצירת מוזיקה.

### גרסה קודמת: v0.7.9

קובץ התקנה:

`dist/matzuka-v0.7.9-watchdog-overlay-debug-signed.apk`

זו גרסת תיקון אחרי v0.7.8:

- נוסף `ServiceRestartReceiver$Companion.smali` ל-overlay, כדי ש-`ServiceRestartReceiver` יהיה שלם ועצמאי יותר בבנייה.
- `work-agent.ps1` בודק כעת שגם companion של ה-restart receiver קיים ב-overlay.

### גרסה קודמת: v0.7.8

קובץ התקנה:

`dist/matzuka-v0.7.8-watchdog-guard-debug-signed.apk`

זו גרסת תיקון אחרי v0.7.7:

- `ServiceRestartReceiver` נוסף במפורש ל-overlay של `apktool_out`, כדי שה-watchdog ישחזר את ה-Guard דרך `ResilienceStarter.restore` גם אם ה-base APK ישתנה.
- `work-agent.ps1` בודק כעת שה-restart receiver קורא ל-`ResilienceStarter.restore`.

### גרסה קודמת: v0.7.7

קובץ התקנה:

`dist/matzuka-v0.7.7-local-model-quiet-debug-signed.apk`

זו גרסת תיקון אחרי v0.7.6:

- ברירת המחדל של הזיהוי הקולי ברקע היא מודל TFLite מקומי בלבד.
- `SpeechRecognizer` לא נפתח אוטומטית ברקע, כדי לצמצם סיכוי לצליל פתיחת מיקרופון או הפרעה לאודיו.
- נוסף מתג ניסיוני נפרד לגיבוי `SpeechRecognizer`, כבוי כברירת מחדל.
- `SystemHealthAgent` ו-`work-agent.ps1` בודקים שהfallback הניסיוני מאחורי הגדרה מפורשת.

סטטוס בדיקות:

- עבר: build, חתימה, `apksigner verify`, בדיקת תוכן APK, צורת מודל TFLite, syntax לסקריפטים, WorkAgent, והערכת מודל מקומית.
- הערכת מודל מקומית: accuracy `0.900`, trigger precision `0.876`, trigger recall `0.946` על דאטה סינתטי.
- חסר: בדיקת ADB על טלפון אמיתי. בדוח האחרון לא היה מכשיר מחובר/מאושר ב-ADB.

### גרסה קודמת: v0.7.6

קובץ התקנה:

`dist/matzuka-v0.7.6-guard-voice-health-debug-signed.apk`

זו גרסת תיקון ובנייה אחרי v0.7.5:

- `EmergencyGuardService` מוגדר כ-`specialUse` בלבד ולא כ-`microphone`.
- נוסף מסך `בדיקת מערכת` פנימי.
- נוסף `HelpWordDetector` עם מודל TFLite bootstrap לזיהוי `הצילו`, `הצילו אותי`, `help`, `help me`.
- המודל עודכן ל-3 מחלקות: `help_he`, `help_en`, `negative`, עם threshold `0.80` ושתי התאמות רצופות לפני טריגר מצוקה.
- שער ההאזנה לא פותח `SpeechRecognizer` בזמן מוזיקה, אלא מסתמך על המודל המקומי כאשר הוא זמין.
- נוספו `matzuka-doctor.ps1`, `work-agent.ps1`, `bootstrap-android-tools.ps1`, ו-`build-patch-apk.ps1`.
- `QuietVoiceGate` כותב אירועי בדיקה ל-logcat עם tag `MatzukaVoiceGate`.
- `matzuka-doctor.ps1` תומך בבדיקות קבלה ל-Guard, קול, בדיקת חיים, מוזיקה, prefs, services, alarms, notifications ו-logcat.
- ה-APK נבנה ונחתם, עבר `apksigner verify`, וכולל את קובצי המודל ו-LiteRT runtime.

סטטוס בדיקות:

- עבר: build, חתימה, `apksigner verify`, בדיקת תוכן APK, צורת מודל TFLite, syntax לסקריפטים, סוכן עבודה, הערכת מודל מקומית.
- הערכת מודל מקומית אחרונה: accuracy `0.900`, trigger precision `0.876`, trigger recall `0.946` על דאטה סינתטי.
- חסר: בדיקת ADB על טלפון אמיתי. בדוח האחרון לא היה מכשיר מחובר/מאושר ב-ADB.

### גרסה קודמת: v0.7.5

קובץ התקנה:

`dist/matzuka-v0.7.5-resilience-lifecheck-debug-signed.apk`

זו גרסת תיקון אחרי בדיקת v0.7.4:

- בדיקת זיהוי קולי פותחת עכשיו מסך מצוקה מדומה עם ספירה לאחור, בלי SMS ובלי שיחה.
- מנגנון הרקע חוזר לבדוק את עצמו כל 15 שניות ומאתחל מחדש את שער ההאזנה אם חוט ההאזנה נתקע.
- בדיקת חיים משתמשת בשירות foreground קצר כדי להעלות את המסך בצורה אמינה יותר, כולל כפתור בדיקה מיידית וכפתור הרשאת מסך מלא להתראות.

### גרסה קודמת: v0.7.4

קובץ התקנה:

`dist/matzuka-v0.7.4-lifecheck-speaker-debug-signed.apk`

זו גרסת שיפור אחרי בדיקת v0.7.3:

- זיהוי קולי של `הצילו` פותח מסך מצוקה עם חיווי ברור: `זוהתה קריאת מצוקה`.
- הספירה לאחור במצב אמת נשארה פעילה.
- בדיקת חיים נפתחת במסך מלא מעל מסך נעילה, מנסה לחזור לקדמה עד אישור, ומונעת סגירה עם Back.
- אם אין אישור בדיקת חיים תוך שעה, נפתחת זרימת מצוקה.
- שיחת מצוקה מנסה להפעיל ספיקר אוטומטית לפני השיחה ובכמה ניסיונות חוזרים לאחר מכן.
- נוספה הרשאת `MODIFY_AUDIO_SETTINGS`.
- הווידג׳ט לא שונה בגרסה הזו.

### גרסת זיהוי קולי שקט: v0.7.3

קובץ התקנה:

`dist/matzuka-v0.7.3-quiet-voice-gate-debug-signed.apk`

זו גרסת שיפור למנגנון הזיהוי הקולי ברקע:

- המנגנון הישן כבר לא מפעיל `SpeechRecognizer` בלולאה רצופה מתוך `EmergencyGuardService`.
- נוסף `QuietVoiceGate`: האזנה שקטה וקלה יותר עם `AudioRecord`.
- רק כשיש קול/דיבור משמעותי נפתח חלון קצר של `SpeechRecognizer` בעברית לזיהוי `הצילו`.
- זיהוי התאמה פותח את זרימת המצוקה החדשה.
- נשמר cooldown כדי לא לפתוח את מנוע הדיבור או את זרימת המצוקה שוב ושוב.
- עדיין נדרש אישור מיקרופון וחיווי המיקרופון של Android יופיע לפי מדיניות המערכת.

### גרסת בדיקת קול: v0.7.2

קובץ התקנה:

`dist/matzuka-v0.7.2-voice-test-debug-signed.apk`

זו גרסת המשך לבדיקת הזיהוי הקולי בצורה בטוחה:

- נוסף מסך `בדיקת זיהוי קולי` מתוך ההגדרות.
- המסך מאזין ל-`הצילו`, מציג תוצאות ביניים/תוצאה סופית, ביטחון אם זמין, ספירת ניסיונות ושגיאות.
- מסך הבדיקה לא שולח SMS, לא מבצע שיחה ולא מפעיל מצוקה גם אם נמצאה התאמה.
- המטרה היא למדוד בפועל איך המכשיר מזהה עברית לפני החלפת מנוע הזיהוי.

### גרסה יציבה מומלצת אם לא בודקים קול: v0.7.1

קובץ התקנה:

`dist/matzuka-v0.7.1-lifecheck-widgetfix-debug-signed.apk`

זו גרסת התיקון אחרי בדיקת v0.7.0:

- לחיצה על מצוקה כבר לא מחזירה למסך הישן.
- מסך ראשון פשוט עם כפתור מצוקה וכפתור הגדרות בלבד.
- מסך הגדרות כולל מספר לחיוג, שלושה אנשי קשר, מצב אמת, זיהוי קולי, הרשאות, סוללה ובדיקת חיים יומית.
- הווידג׳ט פותח מסך החזקה, ורק החזקה רצופה של 5 שניות מפעילה מצוקה.
- כפתור הוספת ווידג׳ט מתוך האפליקציה בודק אם כבר קיים ווידג׳ט ולא מבקש להוסיף נוסף.
- בדיקת חיים יומית לפי שעה מוגדרת, עם אישור `אני בסדר`.
- אם בדיקת החיים לא אושרה בזמן, האפליקציה מנסה לפתוח את זרימת המצוקה לפי מצב ההגדרות.
- שמירת מנגנון guard, watchdog, ועלייה אוטומטית אחרי הדלקת הטלפון.

### גרסת ממשק קודמת: v0.7.0

קובץ התקנה:

`dist/matzuka-v0.7.0-simple-widget-quiet-debug-signed.apk`

גרסה זו נשמרה לבקרה, אך בבדיקה נמצאו בה תקלות:

- לחיצה על מצוקה החזירה למסך הישן.
- היו חסרות הגדרות בסיסיות במסך ההגדרות.
- הווידג׳ט הפעיל מצוקה בלחיצה רגילה במקום דרישת החזקה.
- לא הייתה בדיקת חיים יומית פעילה.

### גרסת יציבות קודמת: v0.6.5

קובץ התקנה:

`dist/matzuka-v0.6.5-bootfix-debug-signed.apk`

זו גרסת הבסיס היציבה לפני שינוי הממשק:

- תיקון BootReceiver כך שהאפליקציה עולה אחרי הפעלת הטלפון.
- שירות Guard קדמי שמנסה להישאר פעיל.
- watchdog שמנסה להחזיר את השירות לאחר סגירת האפליקציה.
- כפתור צף עדיין קיים ומופעל לפי ההגדרות.
- מתאימה אם רוצים את ההתנהגות הישנה עם כפתור צף.

## גרסאות

### v0.6.3 - מקור

קובץ:

`matzuka-v0.6.3-stability-debug.apk`

APK המקור שממנו התחלנו.

### v0.6.5-bootfix

תג Git:

`v0.6.5-bootfix`

APK:

`dist/matzuka-v0.6.5-bootfix-debug-signed.apk`

מטרת הגרסה: שהאפליקציה תחזור לעבוד אחרי הפעלת הטלפון ואחרי סגירת אפליקציות רגילה.

### v0.7.0-simple-widget-quiet

תג Git:

`v0.7.0-simple-widget-quiet`

APK:

`dist/matzuka-v0.7.0-simple-widget-quiet-debug-signed.apk`

מטרת הגרסה: להפוך את השימוש לפשוט ונגיש יותר, עם ווידג׳ט במקום כפתור צף והתראה שקטה אחת במסך הנעילה.

### v0.7.1-lifecheck-widgetfix

תג Git:

`v0.7.1-lifecheck-widgetfix`

APK:

`dist/matzuka-v0.7.1-lifecheck-widgetfix-debug-signed.apk`

מטרת הגרסה: תיקון זרימת המצוקה החדשה, הפרדת מסך בית והגדרות, דרישת החזקה של 5 שניות דרך הווידג׳ט, ומימוש בדיקת חיים יומית.

### v0.7.2-voice-test

תג Git:

`v0.7.2-voice-test`

APK:

`dist/matzuka-v0.7.2-voice-test-debug-signed.apk`

מטרת הגרסה: הוספת מסך בדיקה לזיהוי הקולי של `הצילו`, בלי הפעלת מצוקה ובלי פעולות חירום בזמן בדיקה.

### v0.7.3-quiet-voice-gate

תג Git:

`v0.7.3-quiet-voice-gate`

APK:

`dist/matzuka-v0.7.3-quiet-voice-gate-debug-signed.apk`

מטרת הגרסה: החלפת לולאת זיהוי הדיבור הרצופה בשכבת AudioRecord שקטה יותר, שמפעילה זיהוי דיבור קצר רק אחרי זיהוי קול משמעותי.

### v0.7.4-lifecheck-speaker

תג Git:

`v0.7.4-lifecheck-speaker`

APK:

`dist/matzuka-v0.7.4-lifecheck-speaker-debug-signed.apk`

מטרת הגרסה: חיווי ברור לזיהוי מצוקה קולי, בדיקת חיים קשיחה יותר עם חלון מענה של שעה, והפעלת ספיקר אוטומטית בשיחת מצוקה.

### v0.7.5-resilience-lifecheck

תג Git:

`v0.7.5-resilience-lifecheck`

APK:

`dist/matzuka-v0.7.5-resilience-lifecheck-debug-signed.apk`

מטרת הגרסה: תיקון תצוגת בדיקת קול עם ספירת מצוקה מדומה, חיזוק watchdog ושער ההאזנה השקטה אחרי סגירת אפליקציות, והעלאת מסך בדיקת חיים דרך foreground service.

### v0.7.6-guard-voice-health

APK:

`dist/matzuka-v0.7.6-guard-voice-health-debug-signed.apk`

תיקוני מקור:

`apktool_out/AndroidManifest.xml`

`patch_src/com/matzuka/app/*`

כלי בדיקה ובנייה:

`tools/bootstrap-android-tools.ps1`

`tools/build-patch-apk.ps1`

`tools/matzuka-doctor.ps1`

`tools/work-agent.ps1`

מטרת הגרסה: בניית APK מלא עם Guard שאינו מסומן כ-`microphone` foreground service, מסך בדיקת מערכת, סוכן ADB, סוכן מעקב עבודה, מודל TFLite bootstrap לזיהוי `הצילו/help`, logcat ל-VoiceGate, סף זיהוי זהיר יותר עם שתי התאמות רצופות, ושמירה על מוזיקה בלי פתיחת `SpeechRecognizer` בזמן נגינה.

### v0.7.6-guard-boot-type

תיקון מקור:

`apktool_out/AndroidManifest.xml`

מטרת התיקון: הסרת `microphone` מסוג ה-Foreground Service של `EmergencyGuardService`, כך שה-Guard יישאר `specialUse` בלבד ולא ייחסם בעלייה מרקע/Boot באנדרואיד 14 ומעלה.

### v0.7.7-health-voice-agent

תיקוני מקור:

`patch_src/com/matzuka/app/*`

כלי בדיקה:

`tools/matzuka-doctor.ps1`

`tools/work-agent.ps1`

`tools/build-patch-apk.ps1`

מטרת התיקון: שלב תכנון/מקור שהוטמע בפועל בתוך APK `v0.7.6-guard-voice-health`.

## הערה חשובה על Android

אין דרך אמינה ב-100% להבטיח שאפליקציה תישאר חיה אחרי Force Stop ידני או אחרי שמערכת/יצרן טלפון מחסלים אותה לחלוטין. התיקון משתמש בכלים שמותרים לאפליקציה רגילה: foreground service, boot receiver, watchdog, והתראות קבועות. במכשירים מסוימים עדיין צריך לאשר החרגת סוללה.
