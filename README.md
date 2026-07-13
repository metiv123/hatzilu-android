# Hatzilu Android / הצילו

אפליקציית Android ניסיונית לסיוע בעת מצוקה עבור בני הגיל השלישי ואנשים בסיכון.

> **אזהרת בטיחות:** גרסה 3.0.5 אינה מאומתת לשימוש חירום בשטח ואינה תחליף למוקד חירום, לחצן מצוקה מאושר או השגחה אנושית. טרם בוצעו אימות קולי על אוכלוסיית היעד, מבחן שמונה שעות מלא או מטריצת מכשירי Xiaomi/Samsung.

## מה האפליקציה עושה

- מאזינה מקומית למילת המצוקה "הצילו" באמצעות `AudioRecord` ומודל LiteRT/TFLite.
- אינה שומרת שמע, אינה שולחת שמע ואינה מבקשת הרשאת Internet.
- משתמשת ב־`VoiceInteractionService` וב־Foreground Service מסוג `microphone` לצורך עבודה ברקע.
- מציגה ספירת חירום של 30 שניות לאחר זיהוי.
- מאפשרת ביטול, הסלמה מיידית או הסלמה אוטומטית.
- בעת הסלמה שולחת SMS לאנשי הקשר ומנסה להתקשר לאיש הקשר הראשי.
- אינה מבקשת Audio Focus ואינה משנה את עוצמת המוזיקה.

## מצב הפרויקט

- גרסה: `3.0.5`
- `applicationId`: `com.matzuka.app`
- `minSdk`: 26
- `compileSdk` / `targetSdk`: 35
- ענף ציבורי ראשי: `main`

המודל המצורף אומן על נתונים סינתטיים. הוא מתאים לבדיקת הצינור הטכני, אך אינו מוכיח דיוק על קולות אמיתיים של בני הגיל השלישי. ראו [MODEL_CARD.md](MODEL_CARD.md) ו־[VOICE_DETECTION_RESEARCH.md](VOICE_DETECTION_RESEARCH.md).

## בנייה

דרישות:

- JDK 17
- Android SDK 35

Windows:

```powershell
.\gradlew.bat test lint assembleDebug verifyProductionPolicy
```

macOS / Linux:

```bash
./gradlew test lint assembleDebug verifyProductionPolicy
```

APK הבדיקה נוצר תחת:

```text
app/build/outputs/apk/debug/
```

## חתימת Release

מפתח החתימה אינו נמצא במאגר. בניית release חתומה משתמשת רק במשתני הסביבה המתועדים ב־[SIGNING.md](SIGNING.md).

## מסמכים

- [ארכיטקטורה](ARCHITECTURE.md)
- [Audit ראשוני](AUDIT_M0.md)
- [התקנה ובדיקות מכשיר](INSTALLATION.md)
- [פרטיות](PRIVACY.md)
- [מטריצת בדיקות](TEST_MATRIX.md)
- [Release notes](RELEASE_NOTES.md)
- [עמידות ברקע](RESILIENCE_FIX_NOTES.md)

## דיווח ותרומה

- תקלת רקע או אתחול: השתמשו בתבנית `Background reliability`.
- בעיית זיהוי: השתמשו בתבנית `Voice detection` ואל תצרפו הקלטות או פרטים אישיים ל־Issue ציבורי.
- חולשת אבטחה: פעלו לפי [SECURITY.md](SECURITY.md), ולא דרך Issue ציבורי.
- Pull Requests מתקבלים בכפוף ל־[CONTRIBUTING.md](CONTRIBUTING.md).

## רישיון

המאגר ציבורי לעיון ולתרומות, אך אינו פרויקט קוד פתוח. כל הזכויות שמורות ל־`metiv123`; ראו [LICENSE](LICENSE).
