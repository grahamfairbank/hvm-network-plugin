# NOTICE: sources, attributions, disclaimer and trademarks

## Unofficial project

hvm-network-plugin (HVM Network Topology) is an **independent, unofficial community project**. It is **not** a product of Hewlett Packard Enterprise (HPE) or Morpheus Data, LLC. It is not developed, reviewed, endorsed, sponsored, certified or supported by HPE or Morpheus Data.

The software is provided "as is", without warranty of any kind (see [LICENSE](LICENSE)). Use it at your own risk. Do not contact HPE support about it.

The plugin reads. It changes no host, network, switch or Morpheus setting. For users granted the Operate permission it can flash a port's light for 60 seconds and listen on a port for one LLDP or CDP frame, through fixed commands Morpheus runs on the host. It never asks for or stores credentials. What it shows (for example "VMs cannot move to this host") is information, not advice: check it against your own network and follow HPE's documentation and support guidance.

## Sources and how they were used

This plugin was written from scratch. **No source code, documentation text or images from the third-party sources below are copied into this project.** It interoperates with the products they describe, and they were used only as references, within their published terms:

| Source | Owner / license | How it was used |
|---|---|---|
| [grahamfairbank/vm-tuneup-morpheus-plugin](https://github.com/grahamfairbank/vm-tuneup-morpheus-plugin) and [grahamfairbank/com-morpheus-plugin](https://github.com/grahamfairbank/com-morpheus-plugin) | Same author; MIT license | Sibling projects. Their build tooling (`tools/build.sh`), plugin layout, tab, script loader and route patterns, request checks and the headless browser check were reused and adapted. |
| [HewlettPackard/morpheus-plugin-core](https://github.com/HewlettPackard/morpheus-plugin-core) (`morpheus-plugin-api` 1.5.0 and 1.5.1 from Maven Central) | Morpheus Data, LLC, under the Morpheus Data Plugin Core Source License (PSL) | Used, as the PSL permits, **solely to develop and compile this plugin**. It is a compile-time (`provided`) dependency and is **not bundled in, or redistributed with,** the plugin jar. Its published documentation and published source were read to learn the plugin interfaces (cluster and server tabs, global UI components, controllers and routes, compute servers, networks, virtual switches, running commands on a host). |
| [HPE Morpheus documentation](https://docs.morpheusdata.com/en/9.1/) and its source, [HewlettPackard/morpheus-docs](https://github.com/HewlettPackard/morpheus-docs) | HPE; no license file published | Read for product facts about HVM clusters, virtual switches, networks and Host Profiles. Cited by link and paraphrased; no text copied. |
| [lldpd](https://lldpd.github.io/) and its `lldpcli` manual | Vincent Bernat and contributors (ISC license) | The LLDP daemon's JSON output, read by the plugin on hosts where it runs. Nothing from lldpd is bundled. |
| [systemd `networkctl`](https://www.freedesktop.org/software/systemd/man/latest/networkctl.html), [Linux bonding driver](https://docs.kernel.org/networking/bonding.html), [`ethtool`](https://man7.org/linux/man-pages/man8/ethtool.8.html), [`tcpdump`](https://www.tcpdump.org/manpages/tcpdump.1.html) | Their respective owners | Output formats of the commands the plugin runs on hosts (built-in LLDP listener, bond status, adapter driver, firmware, cable and port light, one-frame captures). Cited by link; no text copied. |
| IEEE 802.1AB (LLDP) and the Cisco Discovery Protocol frame layout as decoded by `tcpdump` | IEEE; Cisco | Field meanings for neighbors (chassis and port IDs, capabilities, VLANs). No text copied. |

### Test data

The test fixtures in `src/test/resources/fixtures` are command output captured on the author's own lab hosts and Morpheus inventory read from the author's lab, with every address, MAC address and host name replaced (`192.0.2.x`, `02:00:00:00:00:xx`, `peer-1`, `cluster-a`) by `tools/mask-fixture.py`. The switch and VM names in them (`leaf-a`, `net-app-01`) are names made up for the lab. One test builds a 16-host, 500-VM cluster from generated data.

### Screenshots

The screenshots in `docs/images` show the plugin on the author's own Morpheus appliance, with cluster, host, VM and Host Profile names and addresses replaced by example values in the page before capture (`cluster-a`, `host-01`, `192.0.2.x`). The Morpheus user interface they show belongs to HPE.

### What the plugin jar contains

Only this project's own compiled classes, two page templates, one script and one stylesheet (in a class). It contains no third-party code. The Morpheus plugin API, Groovy and other runtime libraries are supplied by the Morpheus appliance at run time.

## Trademarks

This project refers to the following names only to describe what it works with (nominative use). No affiliation or endorsement is implied.

- **HPE** and **Hewlett Packard Enterprise**, and the HPE logo
- **HPE Morpheus**, **Morpheus**, **HPE Morpheus VM Essentials**, **HPE Morpheus Advanced**, **HPE Morpheus Enterprise** and **HPE Virtual Machine** (HVM)

These are trademarks or registered trademarks of Hewlett Packard Enterprise Company, or of Morpheus Data, LLC (an HPE company), in the United States and other countries.

**Cisco** and **CDP** are trademarks of Cisco Systems, Inc. **Ubuntu** is a trademark of Canonical Ltd.; **Rocky Linux** is a trademark of the Rocky Enterprise Software Foundation; **Red Hat** is a trademark of Red Hat, Inc.; **SUSE** is a trademark of SUSE LLC. **Linux** is the registered trademark of Linus Torvalds in the U.S. and other countries. **VMware** is a trademark of Broadcom Inc. **Docker** is a trademark of Docker, Inc. **GitHub** is a trademark of GitHub, Inc. Other product and company names are trademarks of their respective owners.
