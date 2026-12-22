# Native Finds

An Android app for identifying the birds, trees and flowers you come across, finding out whether
they're native, and keeping a record of each find with its photo, GPS location and notes.

## What it does

- **Photograph** a bird, insect or other bug, lizard, leaf, flower, fruit, bark or whole plant (or pick a photo from the gallery;
  the find then gets the date the photo was taken).
- **Identify** it:
  - Plants: [Pl@ntNet](https://my.plantnet.org) online (free key, 500 IDs a day), or an on-phone
    plant model (~2,100 species) when offline.
  - Birds: an on-phone bird model (~960 species), works offline.
  - **Ask my PC**: an optional second opinion from a vision model running in Ollama on your own
    computer. See [docs/pc-setup.md](docs/pc-setup.md).
  - Or pick the species yourself by its common, Māori or scientific name, with or without a connection.
  - Older scientific names that the models still use are changed to the ones iNaturalist uses now.
- **Set or move a find's location** on the map, for photos without one or when GPS was off.
- **Species info** from iNaturalist and Wikipedia: photo, description, conservation status, and
  whether it's **endemic, native or introduced** in your region.
- **Region packs**: download the list of birds and plants recorded in a country (New Zealand by
  default; any iNaturalist place works). Matches recorded in the region are ranked first, and
  names and status work offline.
- **Offline mode**: on-phone models and cached data only, with no internet calls. Handy where Google
  and Wikipedia are blocked, or there's no signal.
- **Finds**: list with search, a map (OpenStreetMap), notes, sharing, and CSV export.
- **ID history**: every identification of a find is kept: the matches and their %, how each new photo moved
  the %, each photo's own matches, and how the numbers were worked out. You can switch a find to another
  match from there.
- **My places**: save spots like "My garden" with a size (25 m to 1 km). Finds inside a place are grouped there
  automatically, so you can filter finds by place and see its species list. Places show on the map.
  Each place has a "through the year" page showing the months each species turns up.
- **Bird counts**: a timed tally (10 to 60 minutes) of the most of each species seen at once, the way the
  NZ Garden Bird Survey counts, saved against a place.
- **Dawn chorus**: listen for up to 30 minutes in 30-second clips and save every bird heard as its own find.
- **Unusual species alerts** (optional): a notification when something uncommon that you haven't found is
  seen on iNaturalist near your places. Everyday species, introduced species and pests are left out.
- **Dropbox backup**: finds, photos and sounds to your own Dropbox app folder, daily on Wi-Fi, with restore
  for a new phone. You create a Dropbox app and paste its App key into Settings; nothing is built in.
- **Seen near you**: birds and plants others have recorded on iNaturalist within 1 to 25 km, ticked when
  you've found them, and a map layer of the last 30 days' sightings.
- **Pest alerts** (New Zealand): pest birds and weeds are flagged, with links to report unwanted organisms
  to MPI or check regional council advice. The list is in `app/src/main/assets/pests/nz.csv`.
- **Stats**: life list with first-found dates, species per year (and new each year), hotspots on the map, and
  every bird count you've done.
- **Bird song**: record a calling bird (up to 30 s) and BirdNET identifies it on the phone, offline too. Results are
  filtered to birds recorded in your region, and the recording is saved with the find.

Everything is stored on the phone. Photos are only sent to Pl@ntNet or your own PC when you ask for an
identification; your location is never sent to an identification service.

## Install

1. On your phone, open the [latest release](../../releases/latest) and download `native-finds.apk`.
2. Open it and allow your browser to install apps when Android asks.
3. In the app's **Settings**: add your Pl@ntNet key, check the region, and tap **Download pack**.

New builds are published automatically on every change to `main`, and install over the old version
without losing your finds. Pull request builds keep their APK as an Actions artifact for one day only,
to stay inside the private repo's 0.5 GB Actions storage.

## Build it yourself

Requires JDK 17 and the Android SDK.

```
./scripts/fetch-models.sh     # optional: on-device bird and plant models
./gradlew testReleaseUnitTest assembleRelease
```

`fetch-models.sh` checks each model against a known SHA-256 and stops if one has changed. The name lists in
`app/src/main/assets/names` can be checked against iNaturalist's latest open data with `scripts/check-names.py`.

## Credits

- On-device models: Google AIY vision classifiers (birds V1, plants V1, insects V1), via Kaggle Models.
- Bird-song identification: BirdNET V2.4 (K. Lisa Yang Center for Conservation Bioacoustics, Cornell Lab of
  Ornithology, and Chemnitz University of Technology), CC BY-NC-SA 4.0, downloaded from Zenodo at build time.
- Plant identification: Pl@ntNet API.
- Species data: iNaturalist API and Wikipedia.
- Maps: OpenStreetMap contributors, via osmdroid.
