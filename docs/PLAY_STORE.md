# Publishing on Google Play

App ID `com.urujlabs.trackermap`, developer name **URUJ Labs**. The ID can't change once the app is in a store.

Use the `play` build (`./gradlew bundlePlayRelease`). It monitors and can block whole apps, but does not
block trackers inside other apps, because Play's policies don't allow apps that interfere with other
apps' ads.

Play reviews VPN apps and the "all apps" permission closely. Expect to fill in these declarations.

## VpnService declaration

Play allows `VpnService` for apps whose core feature needs it. Tracker Map is a network monitor, which is
on Play's list of allowed uses. In the Play Console, under App content:
- Core functionality: "Shows which servers, companies and countries each app connects to, using a local
  VPN on the device. No traffic is routed to a remote server."
- Confirm traffic is not sent off the device and is not used for ads.
- The in-app disclosure (last onboarding page) must be shown before the VPN starts. It is, and it needs
  an explicit "Agree and turn on" tap.

## QUERY_ALL_PACKAGES

Needed to name the app behind every connection and to watch installs and updates. Declare the use
"Device search / antivirus / security apps". Point to the spyware scan and the per-app connection list.

## REQUEST_DELETE_PACKAGES

Opens Android's own uninstall question for an app the person picked: a risky one from Alerts, or Tracker Map under its
earlier ID. Android always asks; nothing is removed without that.

## Foreground service type

`specialUse` with the subtype "local VPN network monitor" (set in the manifest). Play asks for a short
video showing the feature; record turning the VPN on and the live globe.

## Data safety form

- Data collected: none leaves the device by default.
- If community scores are turned on: app package, version, tracker domains, companies, a coarse upload
  size and countries are sent to your server. Not linked to the person. Optional.
- Data encrypted in transit: yes (https only).

## Before submitting

- The builds on GitHub are signed with this repository's own key. If Play signs with a key of its own, a phone with the
  GitHub build can't update to the Play one. Decide that before the first upload.
- Play Billing: `app/src/play/.../StoreConfig.kt` has a TODO. Until it's done every feature is unlocked.
- A privacy policy page (required for VPN apps).
- Store listing screenshots: `docs/screenshots` can be a starting point, but Play wants real-device ones.
- Test on a few Android versions (10, 12, 14, 15): VPN behaviour differs.
