# דוח מסירה — Hatzilu 3.0.7

תאריך: 2026-07-13

## קובץ מסירה

- קובץ: `dist/hatzilu-3.0.7-release.apk`
- קישור הורדה חיצוני: `https://gofile.io/d/xUbdeG`
- גודל: 24,014,053 בתים (22.90 MiB)
- Package: `com.matzuka.app`
- גרסה: `3.0.7` (`versionCode 307`)
- minSdk / targetSdk: 26 / 35
- SHA-256: `8b45d039f07e105392a7d8c93cc1f1d300f04de4b8ec1274a5cc4388632cc90b`
- חתימה: APK Signature Scheme v2, ‏RSA-4096
- Certificate SHA-256: `cb6b92478046873e4e28e91faa3b049c2bbf52d51c37a08a63025dd2ddc93078`

## Cloud Guardian

- Worker: `https://hatzilu-cloud-guardian.hatzilu-guardian-metiv.workers.dev`
- Cloudflare D1: פעיל באזור WEUR, סכימה הוחלה בהצלחה.
- Cron: אחת לדקה.
- Firebase: פרויקט Spark ללא חיוב; אימות OAuth עבור FCM הסתיים ב־HTTP 200.
- בדיקת `/healthz`: ‏HTTP 200 עם `{"ok":true}`.
- מפתח השירות נשמר רק כ־Cloudflare Secret מוצפן ואינו נמצא במאגר או ב־APK.

## מה נבדק אוטומטית

- 29 בדיקות יחידה של Android ומדיניות ייצור, ללא כשל.
- lint, בניית debug ובניית release ממוזערת עם R8.
- lint: אפס שגיאות ו־29 אזהרות.
- 8 בדיקות Cloudflare Worker: רישום מוגן, אימות, heartbeat, deadline, Cron sweep, מניעת השתלטות ו־cooldown.
- בדיקת פריסה יבשה של Wrangler וסריקת פרטיות שמונעת קוד שמע/מיקום/אנשי קשר בצד הענן.
- סריקת תלויות npm: אפס חולשות מדווחות.
- אימות חתימת APK, package, versionCode, targetSdk ו־SHA-256.

## מה עדיין מחייב בדיקת שטח

- OneKeyClean, reboot, לילה ושמונה שעות על Xiaomi.
- Samsung ו־Android נקי.
- רישום המכשיר, מסירת FCM אמיתית וזמן ההתאוששות כשהתהליך נסגר. בדיקת OAuth עברה, אך מסירת Push דורשת התקנת APK במכשיר.
- Spotify/YouTube בזמן זיהוי, שיחה/WhatsApp והתאוששות המיקרופון.
- SMS ושיחה אמיתיים בכל תצורת SIM.
- דיוק המודל על קולות אמת של קהל היעד ורעשי בית/טלוויזיה.

מגבלות אלה חוסמות טענה שהמוצר מאומת קלינית או מאומת לשימוש חירום בשטח.
