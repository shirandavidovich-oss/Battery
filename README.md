# Battery: a backup button for a Sunsynk battery

An Android app with one big button: **⚡ charge to 90%** keeps the home battery full as backup for a power cut,
and **back to normal** puts the inverter's settings back exactly as they were.

## How it works
- It signs in to **Sunsynk Connect** with the same email and password as the Sunsynk app (the password is stored
  only on the phone, locked with the phone's Android Keystore).
- The button changes the inverter's **System Mode → Time of Use** settings, as you would by hand:
  every time slot gets **Battery SOC = target** (90% by default, 50–100% with − / +) and **Grid Charge** ticked,
  so the battery charges from the grid up to the target and stays there.
- Before the first change it remembers the slots' SOC, Grid Charge ticks and the Time of Use switch;
  **back to normal** writes those back. If nothing was remembered (e.g. after reinstalling), it sets 25% in every slot.
- Long-press the app icon for **"טען לגיבוי"** and **"חזור לרגיל"**; drag either one to the home screen for a one-tap button.

The Sunsynk calls are unofficial (the ones its own app uses, as in openHAB's Sunsynk binding):
`/anonymous/publicKey` and `/oauth/token/new` (RSA-encrypted password, MD5 signs) to sign in,
`/api/v1/common/setting/{sn}/read` and `/set` for the settings, `/api/v1/inverter/battery/{sn}/realtime` for the %.
Sunsynk can change them without notice.

## Files
- `app/src/main/java/com/shiran/battery/MainActivity.java`: the screens and the button
- `SunsynkApi.java`: the calls to Sunsynk · `Crypto.java`: the login arithmetic · `SettingsBody.java`: what the button changes
- `Vault.java`: what the app keeps on the phone
- `tests/run.sh`: logic tests that run on a computer (also run by every build)

## Builds
Every push to `main` builds `Battery.apk` (GitHub Actions) and publishes it under **Releases**.
Each build is signed with the same key, so it installs over the previous one.
