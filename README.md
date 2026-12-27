<div align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="88" alt="Stet app icon">
  <h1>Stet</h1>
  <p>Private, on-device book ranking and discovery for Android.</p>
</div>

Stet replaces 1–5 star ratings with quick head-to-head book duels to build a personal ranked shelf and taste profile. An on-device taste graph ranks your to-read backlog, builds balanced reading plans, and surfaces new books in the languages you read—without accounts or tracking.

## Highlights

- Pairwise book duels (Glicko) and binary-search Quick Place for instant ranking
- On-device taste profile that learns favorite themes, authors, and dislikes
- Offline-capable recommendations and TBR ranking powered by a bundled CC0 taste graph
- Reading Plan Builder with series-order guards, fiction/non-fiction balance, and diversity constraints
- StoryGraph CSV import, multi-source search/covers, and Google Play Books previews
- Local-only storage with no account required; light, dark, and dynamic themes

## Data & Privacy

Your library, rankings, and reading history stay on your device. The bundled recommendation graph is built exclusively from CC0 public-domain data (Open Library, Wikidata, and Wikipedia Clickstream); network access is used only for optional live search, covers, and previews.

## Development

Install JDK 21, then build the debug APK with `./gradlew :app:assembleDebug` or run unit tests with `./gradlew :app:testDebugUnitTest`. To regenerate the CC0 taste graph from scratch, see `tools/build_cc0_graph.py`.

## License

Code is licensed under [Apache-2.0](LICENSE). The bundled taste graph is dedicated to the public domain under CC0 1.0.
