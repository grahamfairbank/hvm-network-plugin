package io.github.grahamfairbank.hvmnetwork.host

import spock.lang.Specification
import spock.lang.Unroll

class HostCommandsSpec extends Specification {

	static final List<String> FOUND = ['ens1f0np0', 'eno5np0', 'bond0']

	@Unroll
	def "name '#name' is #what"() {
		expect:
		HostCommands.validName(name) == ok

		where:
		name                | ok
		'ens1f0np0'         | true
		'bond0'             | true
		'hvmbr0'            | true
		'eth0.100'          | true
		'ovs-system'        | true
		'123456789012345'   | true
		'1234567890123456'  | false
		''                  | false
		null                | false
		'-i'                | false
		'.hidden'           | false
		'ens1;reboot'       | false
		'ens1 eno1'         | false
		'ens1$(id)'         | false
		'ens1`id`'          | false
		'ens1/../x'         | false
		"ens1\nreboot"      | false
		'ens1:1'            | false
		what = ok ? 'accepted' : 'refused'
	}

	def "a port-taking command needs a name discovered on the host"() {
		when:
		HostCommands.driverInfo('ens9', FOUND)

		then:
		thrown(IllegalArgumentException)

		when:
		HostCommands.driverInfo('ens1;id', ['ens1;id'])

		then: 'even if the discovered list itself held a bad name'
		thrown(IllegalArgumentException)

		when:
		HostCommands.moduleInfo('eno5np0', null)

		then:
		thrown(IllegalArgumentException)
	}

	def "commands are built from the fixed list only"() {
		expect:
		HostCommands.bondStatus('bond0', FOUND) == 'timeout 10 cat /proc/net/bonding/bond0'
		HostCommands.driverInfo('eno5np0', FOUND) == 'timeout 10 ethtool -i eno5np0'
		HostCommands.privateFlags('eno5np0', FOUND) == 'timeout 10 ethtool --show-priv-flags eno5np0'
		HostCommands.moduleInfo('ens1f0np0', FOUND) == 'timeout 15 ethtool -m ens1f0np0'
		HostCommands.captureLldp('ens1f0np0', FOUND) == 'timeout 35 sh -c \'PATH=$PATH:/usr/sbin:/sbin; S=; [ "$(id -u)" = 0 ] || S="sudo -n"; exec $S tcpdump -p -c 1 -nn -v -i ens1f0np0 ether proto 0x88cc\' 2>&1'
		HostCommands.captureCdp('ens1f0np0', FOUND).startsWith('timeout 65 sh -c \'PATH=$PATH:/usr/sbin:/sbin; S=; [ "$(id -u)" = 0 ] || S="sudo -n"; exec $S tcpdump -p -c 1 ')
		HostCommands.blink('ens1f0np0', 10, FOUND) == 'timeout 15 sh -c \'PATH=$PATH:/usr/sbin:/sbin; S=; [ "$(id -u)" = 0 ] || S="sudo -n"; exec $S ethtool --identify ens1f0np0 10\' 2>&1'
	}

	def "blink time is limited to 1 to 60 seconds"() {
		when:
		HostCommands.blink('ens1f0np0', secs, FOUND)

		then:
		thrown(IllegalArgumentException)

		where:
		secs << [0, -1, 61, 3600]
	}

	def "no command in the list sets anything"() {
		given:
		List<String> all = [HostCommands.LINK_STATE, HostCommands.LLDP_DAEMON, HostCommands.LLDP_LISTENER,
			HostCommands.bondStatus('bond0', FOUND), HostCommands.driverInfo('eno5np0', FOUND),
			HostCommands.privateFlags('eno5np0', FOUND), HostCommands.moduleInfo('eno5np0', FOUND),
			HostCommands.captureLldp('eno5np0', FOUND), HostCommands.captureCdp('eno5np0', FOUND)]

		expect:
		all.every { it.startsWith('timeout ') }
		all.every { !(it.replace('2>/dev/null', '') =~ /--set-priv-flags|ethtool -s |\s-K\s|\s-G\s|ip link set|>\s*\//) }
	}

	def "the link-state read is the hand-run command: every physical port, operstate and speed"() {
		expect:
		HostCommands.LINK_STATE.contains('/sys/class/net/*/device')
		HostCommands.LINK_STATE.contains('operstate')
		HostCommands.LINK_STATE.contains('speed')
		!HostCommands.LINK_STATE.contains('\\$')
	}

	def "root-only reads in the snapshot go through sudo -n unless already root; nothing else does"() {
		expect:
		HostCommands.SNAPSHOT.startsWith("timeout 50 sh -c '" + HostCommands.AS_ROOT)
		HostCommands.SNAPSHOT.contains('timeout 5 $S ethtool -m $p')
		HostCommands.SNAPSHOT.contains('timeout 5 $S ethtool --show-priv-flags $p')
		HostCommands.SNAPSHOT.contains('timeout 10 $S lldpcli -f json0 show neighbors')
		HostCommands.SNAPSHOT.contains('timeout 5 ethtool -i $p')
		HostCommands.SNAPSHOT.count('$S ') == 3
		HostCommands.SNAPSHOT.count('sudo -n') == 1
	}
}
