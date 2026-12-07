package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/**
 * Parses the output of {@code HostCommands.SNAPSHOT}: sections that start with {@code @@<name> [arg]}. Each section is
 * parsed by its own parser; a section that fails to parse is recorded in {@link #problems} and the rest still count.
 */
@CompileStatic
class HostSnapshot {
	List<LinkState.Port> ports = []
	Map<String, BondStatus> bonds = new LinkedHashMap<>()
	Map<String, DriverInfo> drivers = new LinkedHashMap<>()
	/** Port to its module readout; absent when the adapter reports none (virtual adapters, RJ45 ports). */
	Map<String, ModuleInfo> modules = new LinkedHashMap<>()
	/** Ports whose adapter can't read a module at all ("Operation not supported"). */
	Set<String> moduleUnsupported = new LinkedHashSet<>()
	Map<String, PrivateFlags> flags = new LinkedHashMap<>()
	/** systemctl is-active lldpd: active, inactive, failed, or null when the section is missing. */
	String lldpdState
	boolean lldpdInstalled
	List<Neighbor> daemonNeighbors = []
	List<Neighbor> listenerNeighbors = []
	/** Section names that could not be read, for the log. */
	List<String> problems = []
	/** False when the output stopped before {@code @@end} (timeout or truncation). */
	boolean complete

	static HostSnapshot parse(String text) {
		HostSnapshot s = new HostSnapshot()
		String name = null
		String arg = null
		StringBuilder body = new StringBuilder()
		(text ?: '').readLines().each { String line ->
			if (line.startsWith('@@')) {
				if (name != null) s.section(name, arg, body.toString())
				String[] parts = line.substring(2).trim().split(/\s+/, 2)
				name = parts[0]
				arg = parts.length > 1 ? parts[1] : null
				body = new StringBuilder()
				if (name == 'end') { s.complete = true; name = null }
			} else if (name != null) {
				body.append(line).append('\n')
			}
		}
		if (name != null) s.section(name, arg, body.toString())
		return s
	}

	private void section(String name, String arg, String body) {
		try {
			switch (name) {
				case 'links': ports = LinkState.parse(body); break
				case 'bond': if (arg) bonds.put(arg, BondStatus.parse(body)); break
				case 'driver': if (arg && body.contains('driver:')) drivers.put(arg, DriverInfo.parse(body)); break
				case 'module':
					if (!arg) break
					if (unsupported(body)) { moduleUnsupported << arg; break }
					ModuleInfo m = ModuleInfo.parse(body)
					if (m.identifier || m.connector || m.vendor) modules.put(arg, m)
					break
				case 'flags':
					if (arg && !unsupported(body)) flags.put(arg, PrivateFlags.parse(body))
					break
				case 'lldpd':
					List<String> lines = body.readLines()
					lldpdState = lines ? lines[0].trim() : null
					String json = lines.size() > 1 ? lines.subList(1, lines.size()).join('\n') : ''
					// lldpcli's own JSON, or an error such as "command not found" when lldpd isn't installed. lldpcli is
					// not executable for the agent's user, so the command runs through sudo and isn't looked up first.
					lldpdInstalled = json.trim().startsWith('{')
					if (lldpdInstalled) daemonNeighbors = LldpDaemon.parse(json)
					break
				case 'listener':
					if (body.contains('LINK')) listenerNeighbors = Listener.parse(body)
					break
			}
		} catch (Throwable ignored) {
			problems << (arg ? "${name} ${arg}".toString() : name)
		}
	}

	static boolean unsupported(String body) {
		String b = (body ?: '').toLowerCase()
		return b.contains('operation not supported') || b.contains('cannot get module eeprom') || b.contains('no such device') || b.trim().isEmpty()
	}

	boolean firmwareLldpAgentOn(String port) {
		return flags[port]?.firmwareLldpAgentOn() == Boolean.TRUE
	}

	/** The bond a port belongs to, by the bond's member list. */
	String bondOf(String port) {
		return bonds.find { String b, BondStatus st -> st.members.any { it.name == port } }?.key
	}
}
