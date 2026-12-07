# HVM Network Topology

An unofficial plugin for HPE Morpheus. For one HVM (HPE Virtual Machine) cluster it shows which VLANs reach which HVM hosts, over which uplinks and physical ports, and which VMs sit on them. It reads; the only action it takes is blinking a port's light for 60 seconds.

**Status: v0.2.0**, the first public release. See [CHANGELOG.md](CHANGELOG.md) and the [releases](../../releases) for the jar.

> **Unofficial community project.** Not affiliated with, endorsed or supported by HPE. See [NOTICE.md](NOTICE.md).

![The Network topology tab on an HVM cluster: VLAN lanes drop onto each host's virtual switches, with the host IP, uplink ports and link per VLAN, notes, Host Profile status and VMs](docs/images/cluster-topology.png)

## Screens

| Where | Screen | Shows |
| --- | --- | --- |
| HVM cluster page, **Network topology** tab | Network topology | One lane per VLAN (Morpheus networks, plus host traffic such as live migration, storage and management) dropping onto the uplink (virtual switch) that carries it on each host; per host the host IP, uplink ports and link *n of m*, notes and warnings, Host Profile status, and its VMs with their NICs. VLAN filter, host and VM search. |
| Same tab, tick **Compare** on 2 to 6 hosts | Compare hosts | What a Host Profile cannot see, side by side: each port (link, speed, upstream switch), uplink mode and active member, members up and LACP, cabling pattern, cable and optics, driver and firmware, VLANs carried; consequences such as a bond on one port, or VMs that cannot move to a host. Host Profile status is shown, not checked again. |
| HVM host page, **Network topology** tab | Host ports | Per physical port: uplink and its role (active, standby, LACP state), link, speed, cable, upstream switch and port and how it was heard, or why nothing was heard. **Listen for LLDP / CDP** and **Blink light** (Operate). |
| VM page, **Network topology** tab | VM path | The VM's NICs, their VLANs, the host uplink that carries each and its physical ports with upstream; which hosts carry all of its VLANs (can and cannot run on); uplink redundancy. |

![Compare hosts with one bond member unplugged on host-02: the port, the active members and the cabling pattern differ, and vs-data on host-02 is on one port](docs/images/compare-hosts.png)

![Host ports on an HVM host: each physical port's uplink and role, link, speed, cable, and the upstream switch and port, or why nothing was heard](docs/images/host-ports.png)

![VM path: the VM's NICs, VLANs, host uplink and physical ports with their switches; which hosts can and cannot run it](docs/images/vm-path.png)

Upstream is found in this order: the LLDP daemon (`lldpd`), then the built-in network listener (`networkctl lldp`), then a capture the user starts. When nothing is heard, the row says why (no link, no LLDP sent, the adapter's own LLDP agent, and so on).

## Versions

| Item | Value |
| --- | --- |
| Plugin version | 0.2.0 |
| Needs | HPE Morpheus 9.1 or later (Plugin API 1.5.0): HVM virtual switches come from the Plugin API from 9.1 |
| Built against | Plugin API 1.5.0; tests also run against 1.5.1 |
| Verified on | HPE Morpheus 9.1.0.1, two-host HVM cluster with bonded virtual switches (active-backup across two leaf switches, LACP to one) and leaf switches that send LLDP and CDP |
| Sized for | 16 hosts and 500 VMs per cluster. The screens' models handle that in well under a second (tested on generated data). Reading a large cluster's inventory through the Plugin API can take minutes on a small appliance, so it is kept and renewed in the background (see below) |

## Permissions

| Permission | Allows |
| --- | --- |
| HVM Network Topology: Read | All four screens, including the read-only host readings |
| HVM Network Topology: Operate | Read, plus Blink light and Listen for LLDP / CDP on a host's port |

Grant them to roles under Administration → Roles after installing. Without Read, the tabs don't appear and every route answers 403; with Read only, the Blink and Listen buttons are replaced by "Needs Operate" and the action routes answer 403 (checked on HPE Morpheus 9.1.0.1). Tenant scoping applies: a user sees only clusters and hosts their tenant owns, and only their own tenant's VMs, unless they are in the master tenant. (Tenant scoping is covered by tests; the lab's license has no subtenants, so it has not been checked on a live Morpheus.)

## Inventory and readings age

The cluster inventory (hosts, networks, virtual switches, VMs and their NICs) is read once per cluster and tenant view and kept. Pages show its age ("Inventory 40 s ago"). After a minute, the next view still gets the kept inventory at once and starts one background read to renew it; an inventory more than 15 minutes old is not shown, and that view waits for a new one. **Read hosts again** waits up to 45 s for a new inventory, then shows the kept one. Host readings follow the table below.

Host Profile status is read by the browser from Morpheus's own API with the user's session, so it follows the user's own Morpheus permissions. The Plugin API has no Host Profile service yet (HewlettPackard/morpheus-plugin-core#304).

## Commands the plugin runs on hosts

Only the commands in `src/main/groovy/io/github/grahamfairbank/hvmnetwork/host/HostCommands.groovy`, each wrapped in `timeout`, over the connection Morpheus already has to each host (its agent). Nothing is installed on the hosts or the manager, and no user text reaches a host: a command takes no argument, or a port name the plugin found on that same host.

| Command | When | Root |
| --- | --- | --- |
| Snapshot: link and speed per physical port (`/sys/class/net`), bonds (`/proc/net/bonding`), `ethtool -i`, `ethtool -m`, `ethtool --show-priv-flags`, `lldpcli -f json0 show neighbors`, `networkctl lldp` | Opening a screen when the last reading is over a minute old, or **Read hosts again** / **Refresh from host** (at most once per 10 seconds per host) | `ethtool -m`, private flags and `lldpcli` |
| `tcpdump -p -c 1` for one LLDP frame (35 s) or CDP frame (65 s) on one port | **Listen for LLDP / CDP** (Operate) | Yes |
| `ethtool --identify <port> 60` | **Blink light** (Operate) | Yes |

The Morpheus agent runs commands as its own user (`morpheus-node`), which has passwordless sudo on HVM hosts; root-only commands go through `sudo -n` (never prompts). Captures and blinks are written to the Morpheus log with the user's name (`hvm-network: AUDIT`). Host commands run only for the plugin script's own request (same origin, `X-Requested-With`); actions only for its POST, with Morpheus's CSRF token.

## Build

Needs only Docker:

```
tools/build.sh
```

This runs the tests against Plugin API 1.5.0, builds `dist/hvm-network-plugin-<version>.jar`, then repeats the tests against Plugin API 1.5.1. With a local JDK 17: `./gradlew test shadowJar`.

The parsers and screen models are tested against real output saved from lab hosts in `src/test/resources/fixtures/` (addresses, MACs and host names masked), so no host is needed to run them. Mask new captures with `tools/mask-fixture.py` before adding them.

## Install

Administration → Integrations → Plugins → Add, and choose the jar. Or, for a lab:

```
ENV_FILE=<file with LAB_MORPHEUS_USER and LAB_MORPHEUS_PASSWORD> MORPHEUS_URL=https://<manager> CA_CERT=<pem> tools/deploy-lab.sh
```

Or download the jar and `SHA256SUMS` from the [latest release](../../releases/latest) and check it with `sha256sum -c SHA256SUMS`.

Then grant the permissions to a role, and open an HVM cluster, host or VM and choose the **Network topology** tab.

To check a deployment end to end in a headless browser:

```
ENV_FILE=... MORPHEUS_URL=... CLUSTER_ID=<id> HOST_ID=<id> VM_ID=<id> [ACTIONS=1] tools/ui-check.sh [out-dir]
```

It opens the cluster tab and Compare hosts, the host's Host ports and the VM's VM path, prints their text and saves screenshots. `ACTIONS=1` also blinks a port and runs a CDP capture.

## Layout

| Path | Contents |
| --- | --- |
| `docs/images/` | The "How it works" infographic and the screenshots |
| `src/main/groovy/.../hvmnetwork/` | Plugin, cluster and server tabs, script loader, routes, inventory reader, stylesheet |
| `src/main/groovy/.../host/` | The fixed host command list and the reader that runs it (snapshot, captures, blink) |
| `src/main/groovy/.../parse/` | Parsers for every host command's output |
| `src/main/groovy/.../model/` | The screens' models: Ports, Topology, Compare, VmPath (pure, tested on lab fixtures) |
| `src/assets/javascript/hvm-network.js` | Fills the tabs from the routes (DOM built with `textContent` only) |
| `src/test/resources/fixtures/` | Masked real command output and inventory, one folder per host layout |
| `tools/` | Build, deploy, browser check, fetch, fixture masking |

## How it works

![How HVM Network Topology works: the browser tabs, the plugin's routes, inventory reader and host reader inside the Morpheus appliance, and the Morpheus agent on each HVM host](docs/images/how-it-works.svg)

## Contributing, security and license

Pull requests and masked command output from your hosts are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems privately: see [SECURITY.md](SECURITY.md). MIT license ([LICENSE](LICENSE)); sources, attributions and trademarks are in [NOTICE.md](NOTICE.md).
