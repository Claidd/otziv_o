# Client navigation RUM rollout

Client RUM has two independent, default-off controls. The backend returns 404
unless `CLIENT_PERFORMANCE_ENABLED=true`, and web/mobile builds send nothing
unless their baked sample rate is greater than zero. Never enable the server
before a revision-pinned sampled client has been built and reviewed.

Payloads contain only allowlisted route templates, navigation categories,
coarse duration buckets, the exact current Git revision and platform. The
backend records one bounded counter. It accepts only its exact baked revision;
URLs, identifiers, UA strings, exact durations and arbitrary tags are rejected.

## Web

The normal deploy builds sample rate 0. To prepare a 1% image use the reviewed
deploy option `-RumSampleRate 0.01`. The build fails unless
`OTZIV_GIT_REVISION` is an exact 40-character SHA and verifies the generated
`dist/frontend/browser/index.html`. Image labels carry both revision and sample
rate; deploy checks labels and HTML before rollout.

After the sampled image is deployed, set `CLIENT_PERFORMANCE_ENABLED=true` in
the protected production env during a separate reviewed configuration rollout.
Start at 0.1–1%, watch rate limits, Prometheus sample counts/cardinality and
backend CPU, then increase only within the hard 10% client cap. Set the backend
flag false first to stop collection immediately.

## Mobile

Mobile production builds run `scripts/inject-rum-metadata.mjs` after Angular.
The source HTML remains disabled. Build a sampled release from a clean exact
revision in PowerShell:

```text
$env:OTZIV_GIT_REVISION = (git rev-parse --verify HEAD).Trim()
$env:OTZIV_RUM_SAMPLE_RATE = "0.01"
$env:OTZIV_MANAGER_CONTROL_BACKGROUND_REFRESH = "false"
npm --prefix mobile run build:prod
```

The command fails if the SHA/rate/boolean is malformed or if the built HTML
does not contain the exact values. Keep manager-control background refresh
false until its separate server-side rollout is proven. Clear the process
environment after building. The signed APK verification/publication controls
remain unchanged.

## Gates and rollback

- Require an adequate `increase(otziv_client_navigation_events_total[...])`
  sample count before evaluating the <=80ms share.
- Alert only after a sustained breach; a low-traffic quantile is not evidence.
- Keep Prometheus sample/label limits and the backend cardinality ceiling.
- Roll back by setting `CLIENT_PERFORMANCE_ENABLED=false`; rebuilding clients
  at rate 0 removes network attempts in later releases.
