# Contributing to Hatzilu

תודה על הרצון לעזור. הפרויקט עוסק בתרחיש רגיש, ולכן כל שינוי חייב להיות קטן, ניתן לבדיקה ומתועד.

## לפני פתיחת Pull Request

1. פתחו Issue המתאר את הבעיה ואת התוצאה הרצויה.
2. אל תצרפו שמע, מספרי טלפון, שמות, מיקום, תוכן SMS או לוגים שאינם מצונזרים.
3. הריצו:

```bash
./gradlew test lint assembleDebug verifyProductionPolicy
```

4. ציינו מה ניתן לבדיקה אוטומטית ומה דורש מכשיר אמיתי.

## כללי שינוי

- אין להוסיף `SpeechRecognizer`, שירות ענן לזיהוי, Audio Focus או שינוי עוצמת מערכת.
- אין לשמור או להעלות PCM/WAV במסלול הייצור.
- אין להוסיף הרשאת Internet ללא דיון ואישור מפורש ב־Issue.
- שינוי במנוע הזיהוי לא ייכלל יחד עם שינוי במחזור החיים של שירות ההאזנה.
- אין להוסיף APK, מפתח חתימה, credential או לוג מכשיר ל־Git.

## תנאי תרומה

By submitting a pull request, patch, issue attachment, or other contribution,
you represent that you have the right to submit it and grant metiv123 a
perpetual, worldwide, non-exclusive, irrevocable, royalty-free, transferable,
and sublicensable license to use, reproduce, modify, create derivative works
from, distribute, publicly display, publicly perform, and commercialize the
contribution under any terms.

This contribution grant does not grant contributors any rights to the existing
project. The repository remains subject to LICENSE.
