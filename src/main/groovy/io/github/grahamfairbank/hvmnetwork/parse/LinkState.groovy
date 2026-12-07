package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic
import io.github.grahamfairbank.hvmnetwork.host.HostCommands

/** Parses the link-state read ({@link HostCommands#LINK_STATE}): {@code <port> <operstate> <speed> Mb} per line. */
@CompileStatic
class LinkState {

	static class Port {
		String name
		/** Kernel operstate: up, down, dormant, lowerlayerdown, notpresent, testing or unknown. */
		String state
		/** Negotiated speed in Mb/s; null when the kernel gives none (down port, or -1 / unknown from the driver). */
		Integer speedMbps

		Map toMap() { [name: name, state: state, speedMbps: speedMbps] }
	}

	static List<Port> parse(String text) {
		List<Port> out = []
		Set<String> seen = [] as Set
		(text ?: '').readLines().each { String raw ->
			String line = raw.trim()
			if (!line.endsWith(' Mb') && line != 'Mb') return
			List<String> f = line.substring(0, line.length() - 2).trim().split(/\s+/) as List<String>
			if (f.isEmpty() || !HostCommands.validName(f[0]) || seen.contains(f[0])) return
			Port p = new Port(name: f[0])
			// An unreadable operstate leaves the speed in the second field.
			List<String> rest = f.size() > 1 ? f.subList(1, f.size()) : []
			if (rest && rest[0] ==~ /-?\d{1,10}/) rest = ['unknown'] + rest
			p.state = rest && rest[0] ==~ /[a-z]{1,20}/ ? rest[0] : 'unknown'
			if (rest.size() > 1 && rest[1] ==~ /\d{1,7}/) {
				int s = Integer.parseInt(rest[1])
				p.speedMbps = s > 0 ? s : null
			}
			seen << p.name
			out << p
		}
		return out.sort { it.name }
	}
}
