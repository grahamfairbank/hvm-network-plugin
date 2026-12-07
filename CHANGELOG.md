# Changelog

## 0.2.0 - Dec 7, 2026

First public release. Lab tests on HPE Morpheus 9.1.0.1: real faults (a bond member unplugged, a switch that stops sending LLDP, lldpd stopped on a host), Read-only and no-permission roles, a VLAN with no working uplink on one host, and about 115 VMs.

- **Inventory served from the cache while it renews.** Reading a large cluster's VMs through the Plugin API can take minutes on a small appliance. An inventory up to 15 minutes old is now shown at once, with its age, while one background read replaces it; after a minute it is renewed. Only the first view (or one after 15 idle minutes) waits. **Read hosts again** waits for a new inventory for up to 45 s, then shows the last one. Two races in the cache were fixed on the way (a finished read could be missed, and a read that finished at once updated the map from inside its own update).
- A server heard on a port (port ID is a MAC address and the description names a server OS, such as Ubuntu or Rocky Linux) is no longer taken for the upstream switch, whether or not it is in the cluster. The row says the switch on that port sends no LLDP or CDP, and Compare treats it as no switch heard.
- A VLAN that a host has configured but whose uplink there has no working port counts as one that host cannot carry: VM path lists the host under "Cannot run on" with the reason ("… has no link (vs-lab down)"), and Compare hosts flags VLANs carried and the VMs that cannot move there.
- Listen for LLDP / CDP and Blink light change the row as soon as they're clicked, instead of when the host has started the command.
- A captured neighbor shows the capture's age, not the host reading's (a CDPv2 capture was shown as "3 min ago").
- Compare hosts: Differences only / Show all rows redraw the last comparison instead of asking the hosts again.
- Buttons keep their colors under the mouse and after a click (Morpheus's own button styles turned their text white).
- The Operate permission's name now says what it allows: "Operate (blink light, LLDP and CDP capture)".
- Added LICENSE (MIT), NOTICE.md, CONTRIBUTING.md, SECURITY.md and screenshots.
- The inventory build time and its steps are logged at info level (one line per build).
- Tests: 127, including the cache and a generated 16-host, 500-VM cluster.

## 0.1.0 - Dec 7, 2026

First build (not published). Needs HPE Morpheus 9.1 or later (Plugin API 1.5.0).

- **Network topology** (cluster tab): one lane per VLAN and per host-traffic segment (live migration, storage, management), tied to its virtual switch by bridge name; per host the uplinks with link *n of m* and LACP state, host IP per VLAN, notes, warnings (port down, LACP not negotiated, uplink out of sync, VLAN missing on a host), Host Profile status, and VMs with their NICs. VLAN filter (faded, not hidden), host and VM search.
- **Compare hosts**: 2 to 6 hosts side by side on what a Host Profile cannot see (ports, uplink mode and active member, members and LACP, cabling pattern, cable, driver and firmware, VLANs carried), with Match or Different per row, a differences-only view, and consequences (a bond on one port, VMs that cannot move to a host). Upstream compared by switch, not port number.
- **Host ports** (host tab): per port the uplink and role, link, speed, cable, and upstream switch and port with how it was heard, or why nothing was heard. **Listen for LLDP / CDP** and **Blink light** (60 s), Operate only, audit-logged.
- **VM path** (VM tab): NICs → VLANs → host uplink → physical ports with upstream; can and cannot run on; uplink redundancy.
- Upstream method order: LLDP daemon, then the network listener, then a capture the user starts. A neighbor on a port that lost link is shown as "last heard"; another HVM host heard on a port is not taken for the switch.
- One snapshot command per host reads everything the screens show (one agent round trip); captures and blinks run on their own pool so they can't hold up readings.
- Root-only reads and actions go through `sudo -n`: the Morpheus agent runs as `morpheus-node`, not root (found on the lab; the spike report had assumed root).
- Host Profile status read by the browser as the user (no Plugin API service; HewlettPackard/morpheus-plugin-core#304).
- The tabs draw their own light surface, so they read the same in Morpheus's light and dark themes.
- Spike-only pieces removed: the link-state route and the inventory diagnostics.
- Verified on HPE Morpheus 9.1.0.1 (two HVM hosts, bonded virtual switches, leaf switches with LLDP and CDP).

## 0.0.0 - Dec 7, 2026 (spike)

- Network topology tab on HVM cluster pages, filled by a plugin script from JSON routes; Read and Operate permissions; tenant scoping.
- Inventory read: hosts and interfaces, networks with VLAN IDs and bridge names, VMs with every virtual NIC, and (Morpheus 9.1) HVM virtual switches with segments and per-host uplink NICs.
- Host link-state read through Morpheus's connection to each host: one plugin-wide pool of four workers, one read per host at a time, a one-minute cache (10-second minimum even on "Read again"), a 30-second limit per request, and the reading's age from the server's clock.
- Inventory cached for one minute per cluster and tenant view; VMs loaded in batches.
- Security review fixes: tenant filters fail closed (networks, hosts), error detail and diagnostics kept from tenant users, the script fills only its own cluster page, the spike-only `queryTimings` route removed.
- Bond status reports whether LACP negotiated; new samples from the rebuilt lab (bonded virtual switches, leaf switches with LLDP and CDP).
- Fixed host command list with interface-name validation, and parsers with tests for every command in the design brief: link state, bond status, adapter driver and firmware, adapter firmware flags, cable or optic readout, LLDP daemon (json and json0), built-in listener, `networkctl list`, short capture and port light.
- New fixtures: `lldpcli -f json0` and wide `networkctl lldp` from the newer-layout host, and the plugin's own link-state output.
- Verified on HPE Morpheus VM Essentials 9.1.0.1.
