# Security policy

hvm-network-plugin is a community project, not an HPE product. Please don't contact HPE support about it.

## Reporting a vulnerability

**Please report security problems privately, not as a public issue.**

Use GitHub's private vulnerability reporting: on this repository, open **Security → Report a vulnerability** ([direct link](https://github.com/grahamfairbank/hvm-network-plugin/security/advisories/new)). Only the maintainer sees the report.

Please include the plugin version and your Morpheus version, what a user (or someone without an account) can do that they shouldn't, which Morpheus permissions they need, and the steps to reproduce it. Use example values (`host-01`, `cluster-a`, `192.0.2.21`, `morpheus.example.com`); never send a real token, password, host name, MAC address or IP address.

This is a community project maintained in spare time. You should get a reply within a week. Confirmed issues are fixed in a new release, with a note in the [changelog](CHANGELOG.md); you'll be credited there unless you'd rather not be.

## Supported versions

Only the latest release gets security fixes.

## What runs where

- **On the appliance only.** The plugin runs inside the Morpheus appliance and uses the plugin API. It makes no network calls of its own, talks to no switch, and sends nothing off the appliance.
- **No credentials.** The plugin has no settings and never asks for, receives or stores a password, key or token.
- **In the browser.** A small script, loaded for users with the Read permission, fills the plugin's tabs from the plugin's own routes on the same appliance. It builds the page with `textContent` only. It also reads Host Profile status from Morpheus's own API with the user's session, so that follows the user's own Morpheus permissions.
- **On HVM hosts**, through the connection Morpheus already has to each host (its agent, which runs as `morpheus-node`; root-only parts use `sudo -n`, which never prompts). Only the commands in `host/HostCommands.groovy`, each wrapped in `timeout`:
  - a read-only snapshot (link, speed, bonds, adapter driver and firmware, cable readout, LLDP neighbors), for Read users opening a screen when the last reading is over a minute old, at most once per 10 seconds per host;
  - for Operate users only: `tcpdump` for one LLDP or CDP frame on one port (35 or 65 s), and `ethtool --identify` on one port for 60 seconds. Both are POSTs with Morpheus's CSRF token, logged with the user's name.

The only variable in any command is a port name that the plugin found on that same host in its last reading. Nothing from the request, the page or Morpheus data is put into a command.

## Permissions model

- **HVM Network Topology: Read** (`hvm-network-read`): all four screens and the host readings.
- **HVM Network Topology: Operate** (`hvm-network-operate`, full): Blink light and Listen for LLDP / CDP.
- Every route checks the permission and the tenant itself before it reads or runs anything. Outside the master tenant, users see only clusters and hosts their tenant owns, and only their own tenant's VMs.
- A GET runs a host command only for the plugin's own script (`X-Requested-With` and a same-origin request). Actions need a POST with the same origin and Morpheus's CSRF token.

## In scope

The plugin jar: its routes, permission and tenant checks, what it shows to which users, the commands it runs on hosts, and the parsing of their output (for example, output that makes the plugin misbehave or show markup in a tab).

## Out of scope

Problems in HPE Morpheus itself, including its agent and host connections (report those to HPE); what a user with a permission can do by design (for example, a Read user seeing switch names and ports, or an Operate user blinking a port light); findings that need an appliance administrator, root on a host, or someone who can already install plugins.
