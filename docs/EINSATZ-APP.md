# Modul Einsatz-App

Android-Alarmierung: Wenn DIVERA einen Einsatz meldet, erhalten registrierte Geräte eine Push-Benachrichtigung in der Feuerwehr-App.

## Phase 3 (aktuell)

| Komponente | Status |
|------------|--------|
| Android-Projekt (`android/einsatzapp/`) | aktiv |
| Server-URL in der App konfigurierbar | aktiv |
| Login + Geräteregistrierung | aktiv |
| Push-Empfang + Einsatzliste | aktiv |
| Pro-Benutzer-Datenfilter (Phase 4) | folgt |

## Server-Adresse in der Android-App

Die URL des Feuerwehr-Managers wird **in der App** eingetragen (gespeichert auf dem Gerät):

- Login-Bildschirm: Feld **Server-Adresse** (z. B. `https://fw-manager.home.arpa`)
- Button **Verbindung testen** (`GET /actuator/health`)
- Nach Login: auf der Startseite **Server-Adresse ändern**

Anleitung: `android/einsatzapp/README.md`

## Phase 2 (Backend)

## Zwei verschiedene Firebase-Dateien

| Datei | Wo | Wofür |
|-------|-----|--------|
| **Dienstkonto-JSON** | Server (`secrets/fcm-service-account.json`) | Backend sendet Push |
| **google-services.json** | Android-Projekt (Android Studio) | App empfängt Push — kommt in Phase 3 |

Die heruntergeladene JSON vom Tab **Dienstkonten** ist **nur für den Server**.  
Für Android Studio brauchst du später eine **zweite** Datei aus Firebase → Android-App anlegen → `google-services.json`.

## Architektur

1. **DIVERA** → Webhook an Feuerwehr-Manager (`POST /api/webhook/divera?unit=…`) **oder** periodischer API-Abruf (Fallback)
2. **Backend** parst Alarm, prüft Modul + `push_enabled` + FCM-Konfiguration
3. **Firebase Cloud Messaging (HTTP v1)** → registrierte Android-Geräte
4. **App** lädt Details über `GET /api/v1/units/{unitId}/divera/alarms`

**Webhook (schnell):** DIVERA muss den Webhook in den Schnittstellen-Einstellungen korrekt eintragen (URL + Secret).

**Polling-Fallback (zuverlässig):** Wenn kein Webhook ankommt, fragt der Server standardmäßig alle **30 Sekunden** die DIVERA-API ab (`feuerwehr.einsatzapp.alarm-poll-enabled`, Standard: an). Dafür reicht der DIVERA Access Key — kein Webhook nötig. Bereits erfolgreich gesendete Alarme werden nicht erneut verschickt.

Push wird nur gesendet wenn:

- Modul `einsatzapp` für die Einheit aktiv ist
- `push_enabled` in den Einsatz-App-Einstellungen (Admin → Schnittstellen)
- FCM serverseitig konfiguriert (`FEUERWEHR_FCM_ENABLED=true` + Dienstkonto-JSON)
- Einsatz nicht geschlossen (`closed=false`)
- Gerät registriert und Nutzer hat `einsatzapp.read`

## FCM einrichten (Server)

### 1. Dienstkonto-JSON aus Firebase

1. [Firebase Console](https://console.firebase.google.com) → Projekt
2. **Projekteinstellungen** → **Dienstkonten**
3. **Neuen privaten Schlüssel generieren** → JSON herunterladen

### 2. JSON hochladen (empfohlen)

**Admin → Einheit → Module → Einsatz-App → Einstellungen** → Firebase-Dienstkonto-JSON hochladen.

Die Datei wird im Datenverzeichnis gespeichert (`/data/einsatzapp/` im Container) — kein Terminal nötig.

### 2b. Alternativ: Datei per Server / .env

```bash
mkdir -p secrets
cp dein-projekt-firebase-adminsdk.json secrets/fcm-service-account.json
```

```env
FEUERWEHR_FCM_ENABLED=true
FEUERWEHR_FCM_SERVICE_ACCOUNT_PATH=/data/fcm-service-account.json
```

Volume in `docker-compose.yml` einkommentieren oder `docker cp` nutzen.

```bash
docker compose up -d --build
```

In der Web-UI unter **Einsatz-App** sollte „FCM: Konfiguriert“ erscheinen.

## REST-API (Android)

### Anmeldung

`POST /api/v1/auth/login`

```json
{ "username": "max", "password": "…" }
```

Antwort bei Erfolg: Session-Cookie (`JSESSIONID`). Bei aktivierter 2FA: `totpRequired: true`.

### Gerät registrieren

`POST /api/v1/einsatzapp/devices` (authentifiziert)

```json
{
  "unitId": 1,
  "fcmToken": "…",
  "deviceLabel": "Pixel 8",
  "platform": "android"
}
```

Das `fcmToken` kommt **von der Android-App** (Phase 3), nicht aus der Dienstkonto-JSON.

### Gerät abmelden

`DELETE /api/v1/einsatzapp/devices`

```json
{ "fcmToken": "…" }
```

### Push-Payload (data)

| Feld | Bedeutung |
|------|-----------|
| `type` | `divera_alarm` oder `manual_alarm` |
| `alarmId` | DIVERA-Alarm-ID (String) |

## Modul aktivieren

1. Adminpanel → Einheit → **Module** → „Einsatz-App“ aktivieren
2. Adminpanel → Einheit → **Schnittstellen** → Push aktivieren
3. Unter **Rollen** Berechtigung „Einsatz-App“ vergeben (Lesen für Push-Empfang)

## Phase 3 (Android Studio)

1. Firebase → **App hinzufügen** → Android, Package `de.feuerwehr.einsatzapp`
2. `google-services.json` nach `android/einsatzapp/app/` kopieren
3. Android Studio → Ordner `android/einsatzapp` öffnen
4. App installieren → **Server-Adresse** eintragen → anmelden

## Fahrzeugstandort

Die Android-App sendet den Tablet-Standort dauerhaft an den Server, auch wenn die App im Hintergrund ist. Android erlaubt zuerst nur „Bei Nutzung der App“. Für den Fahrzeugstandort muss danach **Immer zulassen** gewählt werden. In der App: Einstellungen → Gerät → Standort immer zulassen.

## Fahrzeugbenutzer und Testalarm

Fahrzeugkonten werden unter **Admin → Benutzer → Fahrzeugbenutzer anlegen** erzeugt. Das Passwort kann dort später erneut angezeigt und geändert werden. RFID-Chips sind für Fahrzeugbenutzer nicht vorgesehen.

Unter **Einsatz-App** kann ein Testalarm an ausgewählte Fahrzeuge gesendet werden:

- Zufallsdaten oder manuelle Eingabe
- Die Adresse liegt immer im Ort der Einheit
- Rückmeldungen kommen von echten Personen der Einheit
- Zum Testalarm wird ein Einsatzbericht angelegt
- Beim Beenden des Testalarms wird dieser Bericht wieder gelöscht

## Push im Testmodus testen

1. **Voraussetzungen:** Modul Einsatz-App aktiv, Push in Schnittstellen eingeschaltet, FCM-Dienstkonto hochgeladen, Android-App installiert und angemeldet (gleiche Einheit, Berechtigung `einsatzapp.read`).
2. **Testmodus** aktivieren (Admin → Konfiguration).
3. **Testalarm** öffnen (`/test-alarm`) → bei einem Beispiel **Einsatz starten** klicken.
4. Im Dialog **OK** = Push senden, **Abbrechen** = nur Einsatz auf der Startseite (ohne Push).
5. Ergebnis prüfen: Benachrichtigung auf dem Handy; unter **Einsatz-App** → Push-Protokoll der letzten Versände.

## Dauerhafte Anmeldung (Einsatz-App)

- Server-Session: **30 Tage** Inaktivität (`feuerwehr.security.session-timeout-minutes`, Standard 43200).
- API-Anfragen ohne gültige Session liefern **JSON 401** (kein HTML-Login mehr).
- Die Android-App speichert Zugangsdaten **verschlüsselt** und meldet sich bei abgelaufener Session **automatisch** wieder an.
- **Push-Empfang** funktioniert unabhängig von der Session; nur das Nachladen der Einsatzliste braucht eine gültige Anmeldung.
- **2FA:** Automatische Wiederanmeldung scheitert — App-Account ohne 2FA oder TOTP in der App (Phase 4).
- **Hintergrund:** WorkManager registriert das FCM-Token **täglich** neu am Server (mit stiller Wiederanmeldung). Verbessert Push-Zuverlässigkeit nach langer Inaktivität; 100 % Garantie gibt es wegen Android/FCM nicht — Akku-Optimierung für die App ausschalten.

## Nächste Schritte

- **Phase 4:** Pro Benutzer steuern, ob und welche Einsatzdaten (Adresse, Stichwort, …) er erhält
