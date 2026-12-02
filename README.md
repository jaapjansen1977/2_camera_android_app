# Twee camera’s voor Android

Android-prototype voor bewegingsanalyse met twee telefoons. Dezelfde APK draait op beide toestellen. Op de ene kies je **Bediening**, op de andere **Tweede camera**.

## Eerste versie

- Koppel de telefoons via Bluetooth Low Energy.
- Start en stop beide opnames vanuit de bediening.
- Bewaar de video lokaal met een gedeelde opname-ID en frametijdstempels voor de koppeling.
- Controleer de tijdsuitlijning met een LED-signaal dat in beide beelden zichtbaar is.
- Bouw de test-APK via GitHub Actions zodra de Android-broncode in de repository staat.

De opnamebediening en de synchronisatie van de videoframes worden afzonderlijk getest. Het beoogde eerste testcriterium is aantoonbare uitlijning binnen één frame, oftewel 16,7 ms bij 60 fps. Kruiscorrelatie van gewrichtsbewegingen kan daarna de tijdsuitlijning verfijnen.

## Status

Project opgezet. Android-broncode, buildworkflow en test-APK volgen bij de eerste implementatie.
