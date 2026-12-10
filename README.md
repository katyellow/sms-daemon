<p align="center">
  <img src="assets/sms-screenshot-example.png" width="600" alt="Example SMS alert">
</p>

# Maximize fresh air & save on cooling costs in your home

Have you ever gone outside on a beautiful late-summer evening only to realize it's cooler and less-humid *outside* than it is inside your house?

Rather than getting your A/C to work harder, this always-on, outbound-only SMS daemon (Java 17, Maven) checks the weather at your current lat & long, and sends you a text if the weather is nice enough to warrant turning off your indoor climate controls, and open your windows to let the outside in. It's also helpful in early spring, when you don't want to miss a chance to throw open the windows to get some fresh air after a long winter.

It'll send you a follow-up text as soon as your weather conditions are no longer met - so if it starts to rain, or it gets too cold / hot, you can close your windows to seal the house back up.


## Behaviour
- On startup, `windowsOpen` is false, and it fetches weather for `WEATHER_LAT`/`WEATHER_LON` (Open-Meteo)
- The weather conditions are evaluated to see if it's nice enough to open windows, based on:
  - `WEATHER_MIN_TEMP` / `WEATHER_MAX_TEMP`
  - `WEATHER_MAX_DEW_POINT` ( how nice it *feels* outside based on the air temp and relative humidity)
  - `WEATHER_MAX_PRECIPITATION` (whether it's actively raining)
  - `WEATHER_MAX_POP` (the probability of precipitation, in %)
- If conditions are favourable, and `windowsOpen` is `false`, one text is sent
  - e.g. "Open your windows, it's beautiful outside. Temp 14.3C, dew point 0C, precipitation 0mm, POP 0%"
- If conditions are not favourable, no text is sent and `windowsOpen` remains false
- The weather conditions are checked at each interval (e.g. every 60 mins), until the conditions are met / no longer met
- When weather conditions flip from met (ideal) to unmet (no longer ideal), a follow-up text is sent, to close the windows
  - e.g. `Close your windows - temp 10.0C (outside 14-25C); POP 50% (>= 20%).`
- When weather fetch/parse fails or the text send fails, `windowsOpen` is not flipped. It retries at the next interval tick
- When there's no change in the weather (e.g. it's cold all winter), there is no noisy communication at each interval

## Twilio notes
- This application can use a free trial Twilio account, but you won't be able to send any of the custom text
- trial accounts use the default "from" number, plus a standard test template sms configured by Twilio

## Prereqs
- JDK 17
- Maven

## Create a copy of the env config - do not commit secrets
```sh
mkdir -p ~/.config/sms-daemon && chmod 700 ~/.config/sms-daemon
cp /path/to/repo/.env.example ~/.config/sms-daemon/env   # then edit values
chmod 600 ~/.config/sms-daemon/env
```
Required env configs: `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM`, `SMS_TO`, `WEATHER_LAT`, `WEATHER_LON`

## Build & run (foreground)
```sh
cd ~/sms-daemon
mvn -q -DskipTests package
java -jar target/sms-daemon-1.0.0-SNAPSHOT.jar
```

## Installing as always-on launchd agent (+ removal instructions)
This will stay installed and start again on every login/reboot until you bootout it or delete the plist):
```sh
mkdir -p ~/Library/Logs/sms-daemon
cp ~/sms-daemon/launchd/sms-daemon.plist ~/Library/LaunchAgents/
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/sms-daemon.plist
```

> **Before loading**, edit `/Users/YOUR_USERNAME` in `launchd/sms-daemon.plist` to your actual home directory — launchd does not expand `~`.

Stop the agent but keep it installed (it will start again at next login):
```sh
launchctl bootout gui/$(id -u) ~/Library/LaunchAgents/sms-daemon.plist
```

Stop and remove it completely (no longer starts at login):
```sh
launchctl bootout gui/$(id -u) ~/Library/LaunchAgents/sms-daemon.plist
rm ~/Library/LaunchAgents/sms-daemon.plist
```

If the job is already unloaded, or the plist was already deleted, you can still target it by label:
```sh
launchctl bootout gui/$(id -u)/sms-daemon
```

Remove logs:
```sh
rm -rf ~/Library/Logs/sms-daemon
```
