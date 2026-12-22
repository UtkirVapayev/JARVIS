# Jarvis: shaxsiy Android yordamchi

Matnli va ovozli suhbat, telefon amallari (budilnik, taymer, taqvim, qo'ng'iroq, SMS, ilova, xarita, chiroq, ovoz), shifrlangan xotira, parolli zaxira va himoya qatlami. Android 11 va undan yangi, ekran qulfi o'rnatilgan telefon kerak.

## O'rnatish

1. GitHub'da **Actions → APK** ni oching, oxirgi yashil ishni tanlang va pastdagi **Jarvis** faylini yuklab oling.
2. ZIP ichidagi `Jarvis-N.apk` ni o'rnating.
3. [aistudio.google.com](https://aistudio.google.com/app/apikey) saytidan Gemini kaliti olib, ilovaning Sozlash oynasiga kiriting. Kalitni boshqa joyga yozmang.

## Himoya qanday ishlaydi

| Xavf | Himoya | Joyi |
|---|---|---|
| AI aldanib, o'zboshimchalik qiladi | Model faqat taklif qiladi. Ruxsatni kod beradi, tasdiqni faqat ekran | `core/Policy.kt`, `core/Agent.kt` |
| Sahifa yoki xabar ichida yashirin buyruq | Ulashilgan matn belgilanadi, shundan keyin xotirani o'zgartirish barmoq izi, telefon amallari tasdiq so'raydi | `core/Policy.kt` |
| Tasdiq oynasida boshqa narsa ko'rsatish | Aynan bajariladigan qiymat ko'rsatiladi, ko'rinmas belgilar ochiladi | `core/Safe.kt` |
| Telefon o'g'irlansa | AES-256-GCM. Kalit Android Keystore'da, faqat barmoq izi yoki ekran qulfidan keyin ishlaydi. Ilovadan chiqilsa, darhol qulflanadi | `app/Vault.kt` |
| Tarmoqni tinglash | Bitta manzil, faqat HTTPS, foydalanuvchi sertifikatlariga ishonilmaydi, ochiq port yo'q | `app/GeminiHttp.kt` |
| Ekranni yozib olish, ustidan oyna chizish | `FLAG_SECURE`, Android 12+ da begona oynalar yashiriladi | `app/MainActivity.kt` |
| Zararli kutubxona | Ilovada tashqi kutubxona yo'q (Kotlin standart kutubxonasidan tashqari) | `app/build.gradle.kts` |
| O'zboshimcha qo'ng'iroq yoki SMS | Ilovada bunday ruxsat yo'q. Oyna tayyorlanadi, tugmani foydalanuvchi bosadi. `*` va `#` li xizmat kodlari bloklangan | `core/Phone.kt` |
| Kontaktlar tarqalishi | Ism telefonning o'zida qidiriladi, ro'yxat va raqamlar modelga berilmaydi | `core/Names.kt`, `app/AndroidPhone.kt` |
| Ovoz yashirin yozilishi | Mikrofon faqat "Gapirish" va "Tugatish" orasida ishlaydi, ko'pi bilan 60 soniya. Yozuv faylga tushmaydi, qulflansa o'chadi | `app/Audio.kt` |
| Telefon yo'qolishi | Parol bilan shifrlangan zaxira (AES-256-GCM, PBKDF2 600 000) | `core/Backup.kt` |
| Ruxsatlar sezilmay ko'payishi | CI oltita ruxsatdan boshqasini ko'rsa, APK chiqarmaydi | `.github/workflows/apk.yml` |

## Nimadan himoya qilmaydi

- Yozganlaringiz, ovozingiz va qidirilgan eslatmalar javob olish uchun Google serveriga boradi.
- Root qilingan yoki virus tizim darajasida o'rnashgan telefonda hech bir ilova to'liq himoya bera olmaydi.
- AI noto'g'ri ma'lumot aytishi mumkin.
- Ekran qulfini olib tashlasangiz, shifrlash kaliti yo'qoladi va eski ma'lumotni tiklab bo'lmaydi.

## Yangilash va ma'lumotlar

Yangi APK eskisining ustidan o'rnatiladi, ilovani o'chirish kerak emas: kalit, suhbat va eslatmalar joyida qoladi. Buni uch narsa ta'minlaydi:

- Hamma versiya bitta doimiy kalit bilan imzolanadi. Boshqa kalit bilan imzolangan APK chiqarilmaydi (`signing/cert.sha256`).
- Versiya raqami har safar oshadi.
- Eski ma'lumot formati o'qilishini testlar tekshiradi; o'qilmasa, APK yig'ilmaydi.

### Bir martalik sozlash

Repo **Settings → Secrets and variables → Actions → New repository secret**:

- nomi: `KEYSTORE_PASSWORD`
- qiymati: parol menejeri yaratgan kamida 24 belgili tasodifiy parol

Keyin **Actions → APK → Run workflow**. Birinchi ishda imzo kaliti yaratiladi va shu parol bilan shifrlangan holda `signing/` papkasiga saqlanadi.

**Parolni parol menejerida saqlang va o'zgartirmang.** GitHub uni qayta ko'rsatmaydi; yo'qolsa, eski ilova ustidan yangilab bo'lmaydi. `signing/` papkasini o'chirmang.

Ilovani telefondan o'chirsangiz, ekran qulfini butunlay olib tashlasangiz yoki telefon yo'qolsa, faqat zaxira nusxa qutqaradi: **Sozlash → Zaxira nusxa olish**.

## Qo'lda sinash ro'yxati

- [ ] Birinchi ochilishda barmoq izi so'raladi, bekor qilinsa hech narsa ko'rinmaydi.
- [ ] Ilovadan chiqib qaytilsa, yana qulflangan.
- [ ] "Ertaga bozorga borishni eslab qol": tasdiq oynasi chiqadi, "Rad etish"dan keyin saqlanmaydi.
- [ ] Brauzerdan matn ulashilgach, eslatma saqlash barmoq izi so'raydi.
- [ ] Skrinshot olinmaydi.
- [ ] Yangi versiya eskisining ustidan o'rnatiladi va eslatmalar joyida qoladi.
- [ ] "Gapirish" → savol → "Tugatish": gap o'zbekcha to'g'ri yoziladi va javob ovozda o'qiladi.
- [ ] Zaxira olinadi; "Zaxiradan tiklash" noto'g'ri parolni rad etadi, to'g'risida eslatmalarni qaytaradi.
- [ ] "Ertalab 7 ga budilnik qo'y": Soat ilovasida paydo bo'ladi.
- [ ] "… ga qo'ng'iroq qil": to'g'ri raqam terish oynasida turadi, o'zi qo'ng'iroq qilmaydi.
- [ ] Internet o'chiq bo'lsa, tushunarli xabar chiqadi va savol yo'qolmaydi.
