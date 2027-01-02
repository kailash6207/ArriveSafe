# ArriveSafe

ArriveSafe is a free Android app that can text a contact when you enter a destination zone. Choose a destination pin and an arrival radius: Doorstep (150 m), Stop (350 m), or Town (1 km).

**[Download ArriveSafe for Android](https://github.com/kailash6207/ArriveSafe/releases/latest/download/ArriveSafe.apk)** · [Release notes](https://github.com/kailash6207/ArriveSafe/releases)

1. Open the downloaded APK on your Android phone. If Android prompts you, allow installs from the browser or file manager you used to open it.
2. Open ArriveSafe and grant precise location and SMS permissions. Choose a destination and the contact you want to notify.
3. Tap **Start Monitoring Arrival**. If you're already in the zone, ArriveSafe sends the SMS once it confirms your location.

Requires Android 7.0 or newer, hardware-backed Android Keystore, and a phone that can send SMS. The app is free to download; your carrier's normal SMS charges may apply. This download includes arrival monitoring and SMS. Live AI requires a separately configured relay.

### Maps

**Map Pin** needs no Google API key or billing account. Tap a place label or drag the map, enter a building name and tap the bookmark icon to save it on your phone. Saved labels appear with a star. Choose **Use this pin** to set the arrival destination. **Google Maps** opens the point externally; **Directions** opens external navigation when in-app routing is not configured.

**Offline names** searches saved and township places plus any imported index without online name lookup. Leaflet 1.9.4 is bundled with its license in `app/src/main/assets/leaflet`. Uncached street, satellite and hybrid imagery still requires internet access.

The map picker uses Leaflet with OpenStreetMap street tiles. Submitted searches can use Photon and Nominatim; Android’s geocoder is also available. Places missing from these indexes can still be selected with coordinates or a Google Maps share link.

Debug builds use the public Photon and FOSSGIS OSRM services for occasional testing. **Preview route** requests an online route from the current location to the pin for driving, cycling, or walking. It shows an estimated distance and time without live traffic. Arrival monitoring still uses straight-line distance.

For release builds, set the Gradle properties `arriveSafePhotonUrl` and `arriveSafeRoutingUrl` to the HTTPS origins of your search and routing services. The routing origin must expose the three OSRM profiles under `/routed-car/route/v1/driving`, `/routed-bike/route/v1/cycling`, and `/routed-foot/route/v1/walking`. If no routing origin is configured, the route preview button is hidden. Public demo services are not intended as production backends.

### Township places

Places in the DAE townships of Anupuram, Kalpakkam, Sadras, and Pudupattinam that are missing from OpenStreetMap are listed in `TownshipPlaces.kt`. They are searchable by name, full name, or alias, and keep the coordinates recorded in `Township.csv` or a verified public listing. This includes Anupuram's named residential blocks and towers (such as Kumudham, Thamarai, Malligai, Ganga, Cauvery, and the Valluvar blocks). Township entries with no verified pin are intentionally left out rather than guessed.

### Offline place names

**Import offline places** in the map picker accepts a SQLite GeoNames index. After importing, the **Offline names** chip searches it by name, `name, country`, or `#GeoNames ID` without a network connection. Build an index from the GeoNames free postal/geonames archives with:

```powershell
py -3.12 tools\build_geonames_index.py -o GeoNames-world.sqlite allCountries.zip
py -3.12 tools\build_geonames_index.py -o GeoNames-india.sqlite IN.zip
py -3.12 tools\build_geonames_index.py -o GeoNames-cities500.sqlite cities500.zip
```

The generated indexes and downloaded archives are excluded from git; keep them locally or attach the smaller India/cities index to a release. Offline results are reference pins and can be approximate unless you select them while **Offline names** is active.
