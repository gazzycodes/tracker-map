# Community scores server (optional)

The app works fully without a server. Community scores are off by default. When someone turns them on in
Settings and enters an https server address, the app sends one small report per app per day and can
ask for an app's score (for example before installing it).

The app side is in `app/src/main/kotlin/com/urujlabs/trackermap/work/CrowdClient.kt` and
`core/.../insight/Reports.kt` (`CrowdReport`). The server is not built yet. This is what it needs.

## API

### `POST /v1/reports`

Body: a JSON array of reports.

```json
[
  {
    "package": "com.truecaller",
    "versionCode": 1402060,
    "versionName": "14.2.6",
    "trackerDomains": ["appsflyer.com", "inmobi.com"],
    "companies": ["appsflyer", "inmobi"],
    "upload": "1-10MB",
    "countries": ["IN", "SE", "US"]
  }
]
```

`upload` is one of `<1MB`, `1-10MB`, `10-100MB`, `>100MB` (daily upload for that app).
Reply `204`. Reports never hold IPs, URLs, times, device ids or anything about the person.

### `GET /v1/apps/{package}`

Reply `200` with the latest version's summary, or `404` when there is no data:

```json
{
  "package": "com.truecaller",
  "versions": [
    {
      "versionCode": 1402060,
      "versionName": "14.2.6",
      "reports": 812,
      "trackerCompanies": [{"id": "appsflyer", "share": 0.97}, {"id": "inmobi", "share": 0.64}],
      "countries": [{"code": "SE", "share": 0.99}],
      "upload": {"<1MB": 0.1, "1-10MB": 0.7, "10-100MB": 0.2, ">100MB": 0.0}
    }
  ]
}
```

`share` is the fraction of reports for that version that saw the company or country.
Only show a version once it has reports from enough phones (say 20), so one phone can't be singled out.

## What it takes to run

- Any small server: Ktor or Spring Boot (Kotlin) or a Cloudflare Worker with D1. One table is enough:
  `reports(package, version_code, version_name, day, tracker_domains, companies, upload, countries)`,
  plus a nightly job that rolls it up per version.
- HTTPS (the app refuses plain http).
- Rate limiting per IP, and dropping the IP after rate limiting: don't store it.
- A privacy policy that lists the fields above.
- Cost: a free tier (Cloudflare Workers + D1, Fly.io, Railway) covers thousands of users.
