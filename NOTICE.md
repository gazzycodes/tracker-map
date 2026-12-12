# Third-party data

Tracker Map ships offline data files in `app/src/main/assets/intel/`, built by
`tools/data/build_assets.py` from these datasets. The app shows the same attribution in Settings.

| File | Source | Licence | What it means for us |
| --- | --- | --- | --- |
| `trackers.tsv` | AdGuard companiesdb (`dist/trackers.json`, `dist/companies.json`), github.com/AdguardTeam/companiesdb, based on WhoTracks.Me data | CC BY-SA 4.0 | Commercial use allowed. Credit AdGuard and WhoTracks.Me. The derived `trackers.tsv` is share-alike: anyone may reuse it under CC BY-SA 4.0. The app code itself is not affected. |
| `stalkerware.tsv` | Echap stalkerware-indicators (`ioc.yaml`), github.com/AssoEchap/stalkerware-indicators | CC BY 4.0 | Commercial use allowed with credit. |
| `geo4.bin`, `geo6.bin`, `asn4.bin`, `asn6.bin`, `asn_names.tsv` | sapics ip-location-db, github.com/sapics/ip-location-db | PDDL (public domain dedication) | No conditions. Credit given as a courtesy. |
| `countries.tsv`, `land.bin` | Natural Earth admin-0 countries, 1:50m and 1:110m, naturalearthdata.com | Public domain | No conditions. |

## Datasets we chose not to use

- **Disconnect tracking protection list**: the spec named it, but its licence (CC BY-NC-SA) does not allow
  commercial use. AdGuard companiesdb covers the same ground and allows it.
- **DuckDuckGo Tracker Radar**: CC BY-NC-SA, non-commercial.
- **Exodus Privacy tracker list**: its tooling is AGPL and the terms for reusing its data in a paid app are not clear, so we left it out.

## Attribution text (shown in the app)

> Tracker data: AdGuard companies database, based on WhoTracks.Me (CC BY-SA 4.0). Spyware list: Echap
> stalkerware-indicators (CC BY 4.0). Countries and networks: ip-location-db (public domain). Map: Natural Earth.
