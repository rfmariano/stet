<div align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="88" alt="Stet app icon">
  <h1>Stet</h1>
  <p>Private, on-device book ranking and discovery for Android.</p>
</div>

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2Frfmariano%2Fstet">Get it on Obtainium</a>
  ·
  <a href="https://github.com/rfmariano/stet/releases/latest">GitHub Releases</a>
  ·
  <a href="#google-play-closed-testing">Google Play Closed Testing</a>
</p>

<table>
  <tr>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/assets/readme/shelf-dark.png">
        <source media="(prefers-color-scheme: light)" srcset="docs/assets/readme/shelf-light.png">
        <img src="docs/assets/readme/shelf-light.png" alt="Stet ranked shelf" width="100%">
      </picture>
      <br>
      <b>Ranked shelf</b><br>
      <sub>Top podium, tiers, and status filters</sub>
    </td>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/assets/readme/duel-dark.png">
        <source media="(prefers-color-scheme: light)" srcset="docs/assets/readme/duel-light.png">
        <img src="docs/assets/readme/duel-light.png" alt="Stet pairwise book duels" width="100%">
      </picture>
      <br>
      <b>Pairwise Arena</b><br>
      <sub>Glicko duels and Quick Place ranking</sub>
    </td>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/assets/readme/discover-dark.png">
        <source media="(prefers-color-scheme: light)" srcset="docs/assets/readme/discover-light.png">
        <img src="docs/assets/readme/discover-light.png" alt="Stet Taste DNA and recommendations" width="100%">
      </picture>
      <br>
      <b>For You &amp; Taste DNA</b><br>
      <sub>Offline taste graph and reading plans</sub>
    </td>
  </tr>
</table>

Stet replaces 1–5 star ratings with quick head-to-head book duels to build a personal ranked shelf and taste profile. An on-device taste graph ranks your to-read backlog, builds balanced reading plans, and surfaces new books in the languages you read—without accounts or tracking.

## Google Play Closed Testing

While Stet is in Google Play closed testing, anyone can opt in using the privacy-restricted testers group (members cannot view other members' email addresses or post messages):

1. Join the Google Group: [stet-testers@googlegroups.com](https://groups.google.com/g/stet-testers)
2. Opt in on the web: [Google Play testing opt-in](https://play.google.com/apps/testing/it.rfmariano.stet)
3. Install from Google Play: [Stet on Google Play](https://play.google.com/store/apps/details?id=it.rfmariano.stet)

## Highlights

- Pairwise book duels (Glicko) and binary-search Quick Place for instant ranking
- On-device taste profile that learns favorite themes, authors, and dislikes
- Offline-capable recommendations and TBR ranking powered by a bundled taste graph (CC0/PD + Wikipedia Citations CC BY 4.0)
- Reading Plan Builder with series-order guards, fiction/non-fiction balance, and diversity constraints
- StoryGraph CSV import, multi-source search/covers, and Google Play Books previews
- Local-only storage with no account required; light, dark, and dynamic themes

## Data & Privacy

Your library, rankings, and reading history stay on your device. The bundled recommendation graph (`stet_taste_graph.fcfg` v4) is built from open-licensed public datasets—Open Library, Wikidata, Wikimedia Clickstream, Inventaire.io, and Seattle Public Library (CC0 1.0 / Public Domain), plus non-fiction book co-citations from [Wikipedia Citations (2024)](https://doi.org/10.5281/zenodo.10782978) licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) (see [DATA_LICENSES.md](DATA_LICENSES.md)); network access is used only for optional live search, covers, and previews.

## Development

Install JDK 21, then build the debug APK with `./gradlew :app:assembleDebug` or run unit tests with `./gradlew :app:testDebugUnitTest`. To regenerate the CC0 taste graph from scratch, see `tools/build_cc0_graph.py`.

## License

Code is licensed under [Apache-2.0](LICENSE). The bundled taste graph incorporates CC0 1.0 / Public Domain datasets and non-fiction co-citations derived from Wikipedia Citations (2024) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/); full dataset credits and DOIs are listed in [DATA_LICENSES.md](DATA_LICENSES.md).
