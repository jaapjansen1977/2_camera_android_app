# Twee camera’s voor Android

Een APK voor twee Android-toestellen vanaf Android 10. De testversie gebruikt Bluetooth Classic (RFCOMM). De camera mikt op 30 fps en neemt lokaal op zonder audio.

## Installeren en testen

Download [TweeCameras.apk](https://chatgpt.com/library?file_id=libfile_452b125fc78c819191a6d9e1302d7465&account_id=personal) uit het ChatGPT-account waarin het bestand is geleverd. Hetzelfde installatiebestand werkt op beide toestellen. Als Android vraagt of je apps uit deze bron wilt installeren, kun je die bron tijdelijk toestaan.


1. Installeer dezelfde APK op beide telefoons. Koppel de telefoons onder Android Bluetooth-instellingen.
2. Open de app op beide telefoons. Geef toegang tot camera en, indien gevraagd, apparaten in de buurt.
3. Kies **Tweede camera** op telefoon B. Kies **Bediening** op telefoon A en selecteer telefoon B.
4. Tik op **Voorbereiden**. Wacht tot beide camera’s klaar zijn. Tik op **Opnemen** en later op **Stop**. Beide opdrachten worden ongeveer 1,2 seconde vooruit gepland.
5. Haal de MP4’s uit **Movies/TweeCameras** en de JSON-bestanden uit **Download/TweeCameras** op beide toestellen. Bestanden met dezelfde opname-ID horen samen.

Film voor de eerste synchronisatietest een korte LED-flits die beide camera’s zien. Vergelijk de bijbehorende beelden voordat je de video’s gebruikt voor triangulatie. De app bewaart sensortijdstempels van Camera2-capture-resultaten. De JSON vermeldt of die op hetzelfde lokale tijdstelsel staan als de geschatte Bluetooth-klok. De timinglijst is geen gevalideerde één-op-één index van de MP4-frames. Opnames worden lokaal bewaard per telefoon. Automatisch afknippen, overdragen en synchroniseren met gewrichtsbewegingen zijn vervolgstappen.

<details>
<summary>Optioneel voor ontwikkelaars: zelf een APK bouwen</summary>


Installeer Java, Android SDK Platform 35 en Build Tools 35.0.0. Stel ANDROID_SDK_ROOT in en draai `bash build.sh`. Het script maakt en verifieert `build/TweeCameras.apk`. Gebruik voor opeenvolgende lokale builds dezelfde testkeystore als je de app als update wilt installeren. Een GitHub Actions-run met een nieuw gemaakte testkeystore produceert een apart ondertekende testbuild.

</details>
