# Karaoke Mic

Aplicație Android: vorbești în microfonul telefonului și vocea se aude imediat pe ieșirea audio curentă
(difuzorul telefonului, o boxă Bluetooth sau USB). Merge și în fundal, deci poți pune muzică din altă aplicație.

v1.0: volum voce, ecou reglabil, alegerea microfonului și a direcției (față / spate), indicator de nivel.

v1.1:
- alegerea ieșirii (difuzorul de jos, casca de sus, Bluetooth, USB) și diagnostic pe ecran
- anunță „se redă” (MediaSession), ca mașina / boxa să treacă pe Bluetooth; play/pauză de pe volan = mut
- curățarea vocii: filtru de frecvențe joase, prag de zgomot, anti-microfonie automată, limitator
- reverb de sală (pe lângă ecou), egalizator pentru voce (bas / mediu / înalte)
- motor rapid AAudio (opțional), buffer de ieșire reglabil
- înregistrarea vocii în Muzică/KaraokeMic (WAV)
- butoane în notificare: mut, înregistrare, oprire

Următorii pași: trimiterea sunetului prin Wi-Fi la o plăcuță ESP32 legată pe USB-C la boxă.
