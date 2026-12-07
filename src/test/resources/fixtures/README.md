# Fixtures

Real command output from lab hosts, masked: MAC addresses `02:00:00:00:00:xx`, IPv4 `192.0.2.x`, IPv6 `fe80::x`, peer host names `peer-1`, `peer-2`. Interface names, versions and structure are as captured. Mask new captures with `tools/mask-fixture.py` (it keeps fixed-width tables aligned) and never commit the raw file.

| Folder | Host |
| --- | --- |
| `host-a-newer-layout-nested/` | Nested virtual HVM host, Ubuntu 26.04.1, kernel 7.0, `hvmbr` switches, LLDP daemon active |
| `host-b-older-layout-physical/` | Physical HVM host, kernel 6.8, `bond0` active-backup, Open vSwitch bridges, Intel i40e adapters |

Added Dec 7, 2026 (newer-layout host, captured through the same connection type the plugin uses):

| File | Command |
| --- | --- |
| `lldpcli-json0-show-neighbors.json` | `lldpcli -f json0 show neighbors` (the shape the plugin requests) |
| `networkctl-lldp-wide.txt` | `networkctl --no-pager lldp` over a non-terminal connection: descriptions are not truncated |
| `link-state-plugin-command.txt` | The plugin's link-state read (`HostCommands.LINK_STATE`); identical to the hand-run `ports.txt` |

`host-c-bonded-leaf-fabric/` (added Dec 7, 2026): the lab rebuilt to look like production. Morpheus 9.1 virtual switches `vs-data` (active-backup bond over one port to each of two leaf switches) and `vs-nfs` (LACP bond, two ports to one leaf). The leaves announce themselves over LLDP, and leaf-b also over CDPv2. The hypervisor under this nested lab drops LACP frames, so the LACP bond never negotiates (partner MAC all zeros, one aggregator per member), a real fault the plugin must show. Masking keeps all-zero, broadcast and multicast MAC addresses.

| File | Command |
| --- | --- |
| `proc-net-bonding-active-backup.txt` | `cat /proc/net/bonding/<bond>` for the active-backup bond |
| `proc-net-bonding-8023ad-no-partner.txt` | Same, for the LACP bond with no partner |
| `lldpcli-json0-show-neighbors.json` | `lldpcli -f json0 show neighbors`: each bond member names its leaf and port |
| `networkctl-lldp.txt` | `networkctl --no-pager lldp` |
| `tcpdump-cdp-capture.txt` | The plugin's CDP capture: one CDPv2 frame from leaf-b |
| `tcpdump-lldp-capture.txt` | The plugin's LLDP capture: one frame from leaf-a |
