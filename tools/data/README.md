# Rebuilding the offline data

The app ships ready-built files in `app/src/main/assets/intel/`. Rebuild them when you want fresher
tracker lists or IP ranges (monthly is plenty).

## 1. Download the inputs

Put each dataset in its own folder:

| Folder | From | Files |
| --- | --- | --- |
| `adg/` | github.com/AdguardTeam/companiesdb, folder `dist/` | `trackers.json`, `companies.json` |
| `stalk/` | github.com/AssoEchap/stalkerware-indicators | `ioc.yaml` |
| `geo/` | github.com/sapics/ip-location-db, the server-country and origin-ASN datasets, numeric CSV form | `server-country-ipv4-num.csv`, `server-country-ipv6-num.csv`, `origin-asn-ipv4-num.csv`, `origin-asn-ipv6-num.csv` |
| `ne/` | Natural Earth admin-0 countries as GeoJSON (1:110m saved as `countries.geojson`, 1:50m as `countries50.geojson`) | `countries.geojson`, `countries50.geojson` |

The geo CSVs have no header: `start,end,country` and `start,end,asn,"owner"`, with IPs as integers.

## 2. Build

```
python3 tools/data/build_assets.py \
  --adguard data/adg --stalker data/stalk/ioc.yaml --geo data/geo --ne data/ne \
  --out app/src/main/assets/intel
```

It prints a line per file with counts. Then run `gradle :core:test` in `tools/verify` (IntelTest loads the files).

Licences: see `NOTICE.md` at the project root.
