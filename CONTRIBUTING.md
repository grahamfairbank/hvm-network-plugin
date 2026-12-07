# Contributing to hvm-network-plugin

**Pull requests are welcome.** This is a community project, and it gets better with outside help: output from adapters, switches and host layouts we haven't seen, better wording for what a screen means, results from other Morpheus versions, and documentation.

> This is an unofficial project, not an HPE product (see [NOTICE.md](NOTICE.md)). Contributions are reviewed by the maintainer, not by HPE.

## Before you start

- **Bugs and ideas:** open an [issue](../../issues/new) first if the change is large, so we can agree on the approach.
- **Small fixes:** open a pull request directly.
- **Security issues** (for example, a way around the permission or tenant checks, or a way to change what the plugin runs on a host): please don't open a public issue. See [SECURITY.md](SECURITY.md).
- **Most useful of all:** masked command output from your hosts. Run the snapshot command in `host/HostCommands.groovy` on an HVM host, mask it with `tools/mask-fixture.py`, check the result by eye, and attach it to an issue. A new adapter, bond layout or switch is how the parsers get better.

## Build and test

You only need Docker:

```bash
tools/build.sh
```

This runs the tests against Plugin API 1.5.0 (Morpheus 9.1), builds `dist/hvm-network-plugin-<version>.jar`, then repeats the tests against 1.5.1. Both runs must stay green, and the code must not use anything missing from 1.5.0. With a local JDK 17: `./gradlew test shadowJar`.

To try a build on your own lab appliance, see `tools/deploy-lab.sh` and `tools/ui-check.sh` (headless browser check of all four screens).

## Where things are

- `host/HostCommands.groovy`: every command the plugin can run on a host. Nothing else runs.
- `host/HostReader.groovy`: runs them through Morpheus, caches readings, captures and blinks.
- `parse/`: one parser per command's output, tested on saved output.
- `model/`: the screens (`Topology`, `Compare`, `Ports`, `VmPath`), built from plain maps with no Morpheus types, so they're easy to test.
- `Inventory.groovy`, `InventoryCache.groovy`: reading the cluster from Morpheus.
- `HvmNetworkController.groovy`: the routes, with their permission, tenant and request checks.
- `src/assets/javascript/hvm-network.js`: draws the tabs (DOM built with `textContent` only).

## Guidelines

- **Read, don't change.** The plugin changes no host, network, switch or Morpheus setting. Blink light and the captures are the only actions, behind the Operate permission. Any new action needs a design discussion in an issue first.
- **No credentials.** Never add a setting or prompt for a password, key or token, and never talk to a switch directly. Host commands go through the connection Morpheus already has.
- **Fixed commands only.** Never put user-supplied text, or values from Morpheus data, into a host command. The only variable is a port name the plugin found on that same host. A new command needs a `timeout`, an entry in the README's command table, and a test.
- **Say why, not just what.** When nothing is heard on a port, the row says why. An unknown is not a pass.
- **Tabs never block a page load.** No service calls in a tab's `show()` or template rendering; the script fills the tab from the routes.
- **Tests:** add or update Spock specs for behavior changes, with masked real output where you can.
- **No real data in issues, PRs, fixtures or screenshots.** Replace host, cluster, VM and switch names, IP addresses, MAC addresses and serial numbers with example values (`host-01`, `cluster-a`, `192.0.2.x`, `02:00:00:00:00:01`). On screenshots, replace the value; never blur.
- **Licenses:** don't copy code or text from sources whose license doesn't allow it. The Morpheus plugin API is compile-only and must never be bundled into the jar; don't decompile it. Cite new sources in [NOTICE.md](NOTICE.md).
- **US English** in docs and UI text; "HPE Morpheus" at first mention, then "Morpheus"; "HVM host", not "KVM host".
- Update [CHANGELOG.md](CHANGELOG.md) and, for user-visible changes, the README.

## License of contributions

By contributing, you agree that your contribution is licensed under the project's [MIT license](LICENSE).
