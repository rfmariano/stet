# Bundled Taste Graph Data Licenses & Attribution

Stet's bundled on-device recommendation graph (`app/src/main/assets/stet_taste_graph.fcfg`, binary format v4) is derived solely from open, F-Droid-compatible public datasets:

## CC0 1.0 / Public Domain Sources
- **Open Library** (Internet Archive) — public lists, ratings, reading log, works, and edition metadata ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)).
- **Wikidata** — work identifiers, publication years, awards, series relationships, sitelinks, and multilingual labels ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)).
- **Wikimedia Clickstream** — multi-language Wikipedia article transition counts ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)).
- **Inventaire.io** — open bibliographic multilingual titles and ISBN links ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)).
- **Seattle Public Library** — public library collection classification inventory (Public Domain / Open Data).

## CC BY 4.0 Sources (Attribution)
- **Wikipedia Citations (2024)** — Singh, H., West, R., & Colavizza, G., Zenodo datasets:
  - English Wikipedia Citations (2024): https://doi.org/10.5281/zenodo.10782978
  - French & Italian Wikipedia Citations (2024): https://doi.org/10.5281/zenodo.11185164
  - Spanish Wikipedia Citations (2024): https://doi.org/10.5281/zenodo.11061212
  - German Wikipedia Citations (2024): https://doi.org/10.5281/zenodo.11210434
  - Licensed under **Creative Commons Attribution 4.0 International ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))**.
  - Used to derive anonymized non-fiction book co-citation similarity weights fused into `stet_taste_graph.fcfg`. No raw Wikipedia text or full citation records are redistributed in the app binary.
