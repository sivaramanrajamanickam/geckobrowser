# Maintenance

## Updating GeckoView
1. GeckoView releases follow Firefox every 4 weeks. The dependency is `org.mozilla.geckoview:geckoview:<major>.+`
   in `gradle/libs.versions.toml`; the CI log prints the exact version resolved.
2. For a new major version, check Mozilla's `mobile/android/geckoview/api.txt` diff and the GeckoView
   changelog for removed APIs, and its required `compileSdk`/AGP (read the AAR metadata printed in CI).
3. Match AGP/Kotlin/Gradle to what Firefox for Android uses for that release.
4. Run `./gradlew :core:test :app:assembleRelease` (CI does both).

## Filter lists
Lists update automatically every 6 hours (WorkManager) and on demand in **Settings > Filter lists**.

## Database
Room schema files are exported to `app/schemas`. Add a migration for every schema change; never use
destructive migration in releases.

## Market
See BUILDING_ADDONS.md section 3.2.
