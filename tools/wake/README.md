# "Jarvis" chaqiruv modeli

`wake.bin` shu loyiha uchun sun'iy ovozlarda o'rgatilgan: 900 dan ortiq inglizcha ovoz, qozoqcha, turkcha va ruscha ovozlar, shovqin va xona aks-sadosi bilan. Qiyin namunalar ataylab qo'shilgan: "jarayon", "jarima", "servis", "darvoza", "Travis".

Tartib: `gen3.py 0`, `gen3.py 1` (ovozlar) → `train.py` (belgilar) → `fit.py 15` (o'rgatish) → `final.py` (sinov va eksport).

O'lchov (hammasi sun'iy ovoz, haqiqiy telefon va o'zbek ovozida o'lchanmagan), chegara 2:

- o'rgatishda qatnashmagan ovozlar, alohida aytilgan "Jarvis": 93–100%
- to'xtovsiz gap ichida ("Jarvis, soat necha"): taxminan 80%
- yangi gaplarda xato chaqiruv: 16,8 daqiqada 4 ta (ovoz izi tekshiruvisiz)

Ovoz izi (`speaker.onnx`), chegara 0,50: egasi taxminan 97%, begonalarning 5% ga yaqini o'tadi.

| Fayl | Manba | Litsenziya |
|---|---|---|
| `mel.onnx`, `embed.onnx` | openWakeWord v0.5.1 (Google speech embedding) | Apache-2.0 |
| `speaker.onnx` | 3D-Speaker CAM++ (`speech_campplus_sv_en_voxceleb_16k`), int8 | Apache-2.0 |
| `wake.bin` | shu loyiha | |
