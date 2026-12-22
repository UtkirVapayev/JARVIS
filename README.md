# Jarvis: shaxsiy Android yordamchi

Matnli va ovozli suhbat, "Jarvis" deb chaqirish, egasining ovozini tanish, beshta ko'rinish, telefon amallari (budilnik, taymer, taqvim, qo'ng'iroq, SMS, ilova, xarita, chiroq, ovoz), shifrlangan xotira, parolli zaxira va himoya qatlami. Android 11 va undan yangi, ekran qulfi o'rnatilgan telefon kerak.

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
| Tarmoqni tinglash | Gemini va nutq modeli manzilidan boshqasiga ulanmaydi, faqat HTTPS, foydalanuvchi sertifikatlariga ishonilmaydi, ochiq port yo'q | `app/GeminiHttp.kt` |
| Ekranni yozib olish, ustidan oyna chizish | `FLAG_SECURE`, Android 12+ da begona oynalar yashiriladi | `app/MainActivity.kt` |
| Zararli kutubxona | Bitta tashqi kutubxona: ONNX Runtime (Microsoft), telefondagi ovoz modellari uchun | `app/build.gradle.kts` |
| O'zboshimcha qo'ng'iroq yoki SMS | Ilovada bunday ruxsat yo'q. Oyna tayyorlanadi, tugmani foydalanuvchi bosadi. `*` va `#` li xizmat kodlari bloklangan | `core/Phone.kt` |
| Kontaktlar tarqalishi | Ism telefonning o'zida qidiriladi, ro'yxat va raqamlar modelga berilmaydi | `core/Names.kt`, `app/AndroidPhone.kt` |
| Ovoz yashirin yozilishi | Odatda mikrofon faqat "Gapirish" va "Tugatish" orasida ishlaydi. Qo'lsiz rejim yoqilsa doim tinglaydi, lekin "Jarvis" deyilmaguncha va ovoz tanilmaguncha hech narsa yuborilmaydi. Yozuv faylga tushmaydi, qulflansa o'chadi | `app/Audio.kt` |
| Telefon yo'qolishi | Parol bilan shifrlangan zaxira (AES-256-GCM, PBKDF2 600 000) | `core/Backup.kt` |
| Ruxsatlar sezilmay ko'payishi | CI ro'yxatdagidan boshqasini ko'rsa, APK chiqarmaydi | `.github/workflows/apk.yml` |

## Internetsiz va kalitsiz

| Nima | Qayerda ishlaydi |
|---|---|
| Buyruqlar: budilnik, taymer, taqvim, qo'ng'iroq, SMS, ilova, xarita, chiroq, ovoz, batareya, soat, eslatma | Telefonning o'zida, qoidalar asosida (`core/Brain.kt`) |
| Ovozni matnga aylantirish | Telefonda, 365 MB model bir marta yuklangach (`app/Offline.kt`, `core/Repair.kt`) |
| Javobni o'qish | Gemini ovozi; bo'lmasa telefonning o'z ovozi |
| Erkin suhbat | Hozircha faqat Gemini |

Nutq modeli: Meta Omnilingual ASR 300M CTC, int8 (Apache-2.0), Hugging Face'dagi aniq commit'dan. SHA-256 dasturga yozilgan, mos kelmasa fayl o'chiriladi.

## Qo'lsiz rejim

| Rejim | Jarvis qulflangan paytda | Narxi |
|---|---|---|
| O'chiq | hech narsa | |
| Cheklangan | savol-javob, chiroq, ovoz, batareya | Gemini kaliti barmoq izisiz ochiladigan, kuchsizroq omborda ham turadi |
| Ovoz bilan to'liq | eslatma va kontaktlar ham | ma'lumot kaliti ham o'sha omborda; ovoz yozuvi yoki nusxasi bilan aldash mumkin |

Ovoz izi filtr, qulf emas. Barmoq izi talab qiladigan amallar ovoz bilan hech qaysi rejimda bajarilmaydi (`core/Ears.kt`, `HandsFree`). Android fondagi ilovaga oyna ochishni taqiqlaydi, shuning uchun qo'ng'iroq, SMS va budilnik bildirishnoma orqali bir bosish bilan ochiladi. Telefon qayta yoqilgach, ilovani bir marta ochish kerak.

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
