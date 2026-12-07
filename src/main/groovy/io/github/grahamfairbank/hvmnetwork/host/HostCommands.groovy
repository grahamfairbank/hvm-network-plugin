package io.github.grahamfairbank.hvmnetwork.host

import groovy.transform.CompileStatic

/**
 * The fixed list of commands the plugin may run on a host (design brief v0.6, "Host commands"). Nothing outside this
 * class reaches a host, and no free text from a user ever does: a command either takes no argument, or takes a port
 * or bond name that must be one the plugin discovered on that same host and must look like a Linux interface name.
 *
 * Every command is wrapped in {@code timeout}, on top of the plugin's own timeout on the call.
 *
 * The Morpheus agent runs commands as its own user ({@code morpheus-node} on Morpheus 9.1, with passwordless sudo),
 * not as root. Commands that need root therefore go through {@code sudo -n} (never prompts) unless they already run
 * as root ({@link #AS_ROOT}); found on the lab in v0.1, where blink answered "Operation not permitted".
 *
 * v0.1 reads a host with one call, {@link #SNAPSHOT}: the brief's read-only commands for every physical port, run in
 * one shell so the page costs one agent round trip per host. Captures and blink take a port name and run on demand.
 */
@CompileStatic
class HostCommands {

	/** Linux interface names: at most 15 characters (IFNAMSIZ - 1), and here only letters, digits, '.', '_' and '-'. */
	static final java.util.regex.Pattern IFACE_NAME = ~/^[A-Za-z0-9][A-Za-z0-9._-]{0,14}$/

	static boolean validName(String name) {
		return name != null && IFACE_NAME.matcher(name).matches()
	}

	/**
	 * Link state and speed of every physical port (those with a {@code device} link in sysfs, except SR-IOV virtual
	 * functions, which have {@code device/physfn}), one line each:
	 * {@code <port> <operstate> <speed> Mb}. Speed is empty when the kernel refuses to read it (a down port). Same
	 * output as the hand-run read saved in fixtures (ports.txt). Not root; changes nothing.
	 */
	static final String LINK_STATE = "timeout 10 sh -c 'for d in /sys/class/net/*/device; do p=\${d%/device}; p=\${p##*/}; " +
		"[ -e /sys/class/net/\$p/device/physfn ] && continue; " +
		"echo \"\$p \$(cat /sys/class/net/\$p/operstate 2>/dev/null) \$(cat /sys/class/net/\$p/speed 2>/dev/null) Mb\"; done'"

	/**
	 * Sets $S to "sudo -n" unless the shell already runs as root, and adds the sbin directories to PATH (the agent
	 * user's PATH lacks /usr/sbin, where lldpcli lives). Prefix root-only commands with $S.
	 */
	static final String AS_ROOT = 'PATH=$PATH:/usr/sbin:/sbin; S=; [ "$(id -u)" = 0 ] || S="sudo -n"; '

	/** Every physical port, as in {@link #LINK_STATE}: the shell loop header shared by the snapshot's sections. */
	private static final String EACH_PORT = 'for d in /sys/class/net/*/device; do p=${d%/device}; p=${p##*/}; [ -e /sys/class/net/$p/device/physfn ] && continue; '

	/**
	 * One read of everything the page shows from a host, in sections that start with a line {@code @@<name> [port]}:
	 * {@code links} (as {@link #LINK_STATE}), {@code bond <name>} for each bond (/proc/net/bonding), and per physical
	 * port {@code driver} (ethtool -i), {@code module} (ethtool -m, first 60 lines) and {@code flags}
	 * (ethtool --show-priv-flags), then {@code lldpd} (whether the LLDP daemon runs, then its neighbors as json0) and
	 * {@code listener} (networkctl lldp), ending with {@code @@end}. Takes no argument: the port and bond names come
	 * from the host itself. Root for the module, flags and LLDP daemon reads ({@link #AS_ROOT}); changes nothing. Each command has its own timeout.
	 */
	static final String SNAPSHOT = "timeout 50 sh -c '" + AS_ROOT +
		'echo "@@links"; ' + EACH_PORT + 'echo "$p $(cat /sys/class/net/$p/operstate 2>/dev/null) $(cat /sys/class/net/$p/speed 2>/dev/null) Mb"; done; ' +
		'for b in /proc/net/bonding/*; do [ -e "$b" ] || continue; echo "@@bond ${b##*/}"; cat "$b"; done; ' +
		EACH_PORT + 'echo "@@driver $p"; timeout 5 ethtool -i $p 2>&1; echo "@@module $p"; timeout 5 $S ethtool -m $p 2>&1 | head -60; ' +
		'echo "@@flags $p"; timeout 5 $S ethtool --show-priv-flags $p 2>&1; done; ' +
		'echo "@@lldpd"; systemctl is-active lldpd 2>&1; timeout 10 $S lldpcli -f json0 show neighbors 2>&1; ' +
		'echo "@@listener"; timeout 10 networkctl --no-pager lldp 2>&1; echo "@@end"' + "'"

	/** /proc/net/bonding/<bond>. Not root; changes nothing. */
	static String bondStatus(String bond, Collection<String> discovered) {
		return "timeout 10 cat /proc/net/bonding/${checked(bond, discovered)}"
	}

	/** ethtool -i <port>: driver and firmware. Not root. */
	static String driverInfo(String port, Collection<String> discovered) {
		return "timeout 10 ethtool -i ${checked(port, discovered)}"
	}

	/** ethtool --show-priv-flags <port>: adapter firmware flags (read only; the plugin never sets a flag). Root. */
	static String privateFlags(String port, Collection<String> discovered) {
		return "timeout 10 ethtool --show-priv-flags ${checked(port, discovered)}"
	}

	/** ethtool -m <port>: cable or optic module readout. Root. */
	static String moduleInfo(String port, Collection<String> discovered) {
		return "timeout 15 ethtool -m ${checked(port, discovered)}"
	}

	/** LLDP daemon neighbors, stable JSON shape for any number of neighbors. Root. */
	static final String LLDP_DAEMON = 'timeout 15 lldpcli -f json0 show neighbors'

	/** Built-in network listener neighbors. Not root. */
	static final String LLDP_LISTENER = 'timeout 15 networkctl --no-pager lldp'

	/**
	 * Short capture for one LLDP frame (35 s; LLDP is sent every 30 s by default). Root. On demand only. {@code -p}: no
	 * promiscuous mode, so the port's state is not changed (LLDP and CDP go to multicast addresses the port accepts
	 * when a listener has joined them; confirm on hardware). Output includes tcpdump's own count lines (stderr).
	 */
	static String captureLldp(String port, Collection<String> discovered) {
		return asRoot(35, "tcpdump -p -c 1 -nn -v -i ${checked(port, discovered)} ether proto 0x88cc")
	}

	/** Short capture for one CDP frame (65 s; CDP is sent every 60 s by default). Root. On demand only. */
	static String captureCdp(String port, Collection<String> discovered) {
		return asRoot(65, "tcpdump -p -c 1 -nn -v -i ${checked(port, discovered)} ether host 01:00:0c:cc:cc:cc")
	}

	/** Blink a port's light for 1 to 60 seconds; it stops by itself. Root. Operate permission and audit log (v0.1). */
	static String blink(String port, int seconds, Collection<String> discovered) {
		if (seconds < 1 || seconds > 60) throw new IllegalArgumentException('Blink time must be 1 to 60 seconds.')
		return asRoot(seconds + 5, "ethtool --identify ${checked(port, discovered)} ${seconds}")
	}

	/**
	 * A fixed root command (no quotes inside; port names are checked) with its timeout, through sudo -n unless already
	 * root. {@code exec} lets the timeout's signal reach the command itself. stderr is part of the output.
	 */
	static String asRoot(int seconds, String command) {
		return "timeout ${seconds} sh -c '${AS_ROOT}exec \$S ${command}' 2>&1"
	}

	/**
	 * How long the plugin waits for a command: the command's own {@code timeout} plus 10 seconds for the agent round
	 * trip. Commands without a timeout prefix get 20 seconds.
	 */
	static long timeoutMs(String command) {
		def m = command =~ /^timeout (\d+) /
		return m.find() ? (Long.parseLong(m.group(1)) + 10L) * 1000L : 20_000L
	}

	/** The name, if it is valid and was discovered on this host; otherwise an IllegalArgumentException. */
	static String checked(String name, Collection<String> discovered) {
		if (!validName(name)) throw new IllegalArgumentException('Not a valid interface name.')
		if (discovered == null || !discovered.contains(name)) throw new IllegalArgumentException('Interface not found on this host.')
		return name
	}
}
