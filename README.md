# TravelMesh

A searchable London rail map you can install on your phone: all Tube lines, DLR, Elizabeth line, every London Overground line and the cable car.

- Search any station or line
- Plan a route for a chosen date and time, with platform direction, changes and journey time
- Live next-train times from TfL (Tube, DLR, Overground, Elizabeth line) for journeys leaving within 30 minutes; live SWR departures with your own free Rail Data Marketplace key (Settings, stored only on your device)
- Takes account of weekend and night services, Christmas, planned engineering works (to 10 Jan 2027) and strikes
- 100+ London attractions on the map with photos and descriptions from Wikipedia, searchable, with nearest stations
- River boats (RB1, RB4, RB6 and the Woolwich Ferry) with all piers, live boat times and walking links to nearby stations, which can be turned off
- South Western Railway lines (main line to Woking, Guildford and Basingstoke, suburban, Windsor and Reading lines), which can be turned off
- 87 popular restaurants (iconic institutions and Time Out's 2026 top 50)
- Walking directions from any of the 3 nearest stations to an attraction or restaurant (OpenStreetMap routing), with links to Apple and Google Maps
- Street map with road names (© OpenStreetMap contributors) appears under the lines when you zoom in, so walks and bus stops are easy to follow
- ☕ Costa and Caffè Nero coffee shops (from the brands' store finders via All the Places and Caffè Nero's store list), with opening hours, open-now status, nearest stations and bus stops, and routes from or to each shop
- 🏥 Hospitals from the NHS website's hospital list (NHS and independent), with major A&E departments marked and visible from further out; cards show phone, website, nearest A&E, stations and buses, and route from or to the hospital
- 🎤 Voice: tap the microphone and say your journey, e.g. “from Woking to the London Eye”, “to St Peter’s Hospital” (from where you are) or “Waterloo to the nearest Costa”; the answer is read back. Ask “what time is the next bus/train to …” or “what time do I need to leave to get the fast train home” and it tells you the departure, when to leave and when you arrive (with live bus times where TfL has them). Natural phrases work too: “how do I get to … from …”, “what’s the quickest route to …”, “which bus goes to …”, and you can add “by bus” (buses only), “with buses” (buses as well as trains), “by tube” (no buses), “step free”, “by car”, “tomorrow at 9”, “at half past five”, “in 20 minutes” or “tonight”. Car parks, Santander bike docks, Costa and Caffè Nero, hospitals, restaurants, bars, attractions, piers and people sharing their location with you can all be said by name, or as “the nearest …” / “a car park near …”
- 📍 Live location sharing: share a private link; people who open it in TravelMesh see your position live until it ends or you stop. Positions are encrypted on the phone (AES-GCM, key only in the link) and relayed through ntfy.sh
- 🅿️ Car parks: public car parks from OpenStreetMap plus TfL, APCOA, Q-Park and NCP lists, with spaces, charges, hours and one-tap Google Maps navigation; parking suggestions near your destination when driving
- Find the nearest stations to a postcode or your location (postcodes via postcodes.io)
- Works offline once installed

Not live data: always check TfL on the day. Not affiliated with Transport for London. The map layout is original and is not the official Tube map.

Station and line data: based on [nicola/tubemaps](https://github.com/nicola/tubemaps), [oobrien/vis](https://github.com/oobrien/vis) and [davwheat/uk-railway-stations](https://github.com/davwheat/uk-railway-stations) data.

## iPhone widget (Scriptable)

1. Install **Scriptable** (free) from the App Store.
2. Open `tube-routes-widget.js` in this repository, tap **Raw**, and copy all of it.
3. In Scriptable tap **+**, paste, and name the script *TravelMesh*. Run it once to preview, or to add your Rail Data key for live SWR trains (stored in Scriptable's Keychain on your phone).
4. Add a Scriptable widget to your Home Screen, long-press it → **Edit Widget**, choose the *TravelMesh* script, set **When Interacting** to *Run Script*… or leave as is, and type a station name (for example `Bank` or `Woking`) in **Parameter**.

The widget shows live departures and opens TravelMesh at that station when tapped.

## Android shortcuts

Long-press the TravelMesh icon for shortcuts: Plan a route, Nearest stations, Woking live departures and Settings. Links like `?station=Bank` open the app straight to a station.

## Home-screen widget (Android)

`board.html` is a compact live departures page sized for a widget:

    https://travelmesh.co.uk/board.html?station=Woking

Options: `station=` (any station name), `rows=` (3–15, default 8), `refresh=` (seconds, default 60).
Show it on the home screen with a "web page widget" app from the Play Store. SWR trains need your
Rail Data key, which you type into the page itself; it is stored only on the phone.

## Live features (December 2026)

- Live line status pill under the search bar; suspended lines are left out of routes for the next 3 hours.
- Saved journeys (☆ Save) and recent journeys in Plan a journey.
- "Leave by" times for routes with an SWR train (needs your Rail Data key), with a last-trains warning late at night.
- Pay-as-you-go fares (peak/off-peak) and the daily cap, from TfL's fare API.
- Step-free option, using TfL's journey planner, with live lift outages.
- Santander Cycles docks with live bikes, e-bikes and spaces (Settings).
- Restaurant and bar filters by type, cuisine or name (Settings).
- Station facilities (toilets, lifts, Wi-Fi) on station cards.
- Bus routes: type a bus number (e.g. 38, N38) to see the route and its stops, with live times at each stop.
- Thameslink: Bedford, Luton, St Albans, Peterborough and Welwyn Garden City through the core to Brighton, Gatwick, Sutton, Sevenoaks and Rainham (switch with National Rail in Settings).
- Station cards list the bus routes stopping within about 300 m; tap one for its route and live times at the nearest stop.


## AI assistant (Gemini)

The 🤖 Ask button (and voice, for questions the built-in voice engine can't handle) sends the question to `worker/ai-worker.js`, a Cloudflare Worker at `ai.travelmesh.co.uk/ask` that holds the Gemini API key as a secret, only answers travelmesh.co.uk, and limits each phone to 12 questions a minute. Gemini decides which of the app's tools to call (`plan_journey`, `nearest`, `place_details`, `line_status`, `station_busyness`, `my_places`); the tools run in the app with live TfL/rail data and the result goes back to Gemini to phrase a short answer, so times and prices always come from live data. Toggle in Settings. Model: `MODEL` variable on the Worker (default `gemini-3.1-flash-lite`).

## Busyness and offline

Station cards show TfL’s live busyness (share of the station’s usual busiest) and the typical busiest times for today; routes show it for the start and end stations. Street map tiles you’ve viewed are kept (up to 4,000) so the street map works offline, and an “Offline” pill shows what still works.

## Theatres

`theatres.json` holds about 320 theatres across London and the surrounding counties (OpenStreetMap `amenity=theatre`, plus arts centres named as theatres; rebuilt with build/theatre.py from Geofabrik extracts). They show as purple 🎭 circles (major ones from further out), with a card giving the address, access, a what’s-on link, nearest stations and car park, and routes. Search “theatre”, “theatres near Woking”, or a theatre’s name; voice understands theatre names and “the nearest theatre to …”. Toggle in Settings.

## Android app and Line Status widget

`android/` is a small native Android app. It opens travelmesh.co.uk full screen in Chrome (a Trusted Web Activity, so voice, location and your saved settings work as they do in Chrome), and adds a **Line status** Home screen widget. The widget fetches every line's status straight from TfL's open API every 15 minutes in the background (WorkManager, only when online), stores the last result so it still shows something offline, and has a refresh button. Tapping a line opens the app on that line (`#line=<tfl id>`). It needs nothing else running: not Claude, not the browser.

Version 1.1 adds **background location sharing**: in the web app's share bar, “🔒 Keep going when locked” (automatic inside the app) hands the share to a native foreground service (`ShareService`), which keeps sending the same AES-GCM encrypted updates to the same ntfy.sh topic with the screen off, under an ongoing “Sharing your location” notification with a Stop button. Stopping in the web app stops it too (`travelmesh://stop`).

- Download: https://travelmesh.co.uk/android-app/TravelMesh.apk
- `/.well-known/assetlinks.json` ties the app to the site so it opens without a browser bar (`.nojekyll` lets GitHub Pages serve that folder).
- Build locally: `cd android && TM_KEYSTORE=/path/travelmesh-release.jks TM_KEYSTORE_PASSWORD=… gradle assembleRelease`. The signing key is never committed. Keep it safe: updates must be signed with the same key.
- GitHub Actions (`.github/workflows/android.yml`) builds the APK on changes to `android/` once the `TM_KEYSTORE_B64` and `TM_KEYSTORE_PASSWORD` repository secrets are set.

## Journey extras (v92)

- **⚡ EV chargers**: about 1,200 public charge points from OpenStreetMap (`ev.json`), off by default under Settings. Search "ev chargers near Waterloo" or "rapid chargers", or ask by voice or AI ("nearest EV charger to Woking").
- **📅 Planned works**: each route lists TfL's published closures for its lines (including SWR and Thameslink) over the next 8 days.
- **💷 Delay refunds**: links to SWR and Thameslink Delay Repay (15 min) and TfL refunds (Tube and DLR 15 min, Overground and Elizabeth line 30 min). A train on the leave-by board that's 15+ min late is flagged.
- **🚕 Taxi fallback**: late at night, or when nothing runs, a rough minicab estimate and booking links.
- **⏰ Leave reminders, 🔔 get-off alerts, 🚨 delay alerts**: in the Android app (1.2) these run on the phone itself, with the screen locked and TravelMesh closed. On the web, reminders and get-off alerts work while the page stays open.

### Android 1.2

`AlertsActivity` takes `travelmesh://remind`, `travelmesh://getoff` and `travelmesh://commute` from the web app. Reminders use `AlarmManager`; get-off alerts use a short-lived location foreground service (stops at the stop or after 3 hours); watched journeys are checked by WorkManager every 15 minutes in the 90 minutes before the usual departure, using TfL's open line-status API (no Rail Data key needed), with a "Stop watching" button on each alert.


## Website and app addresses

The website (features, downloads, privacy) is the front page at `/`. The app lives at `/app/` (its page uses `<base href="/">`, so data files stay at the site root). Old links, setup links, shared-location links and home-screen icons that open `/` are sent on to `/app/` by a small script on the front page. Android 1.3 opens `/app/`.
