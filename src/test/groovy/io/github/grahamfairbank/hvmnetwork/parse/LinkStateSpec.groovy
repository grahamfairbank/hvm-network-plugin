package io.github.grahamfairbank.hvmnetwork.parse

import io.github.grahamfairbank.hvmnetwork.Fixtures
import spock.lang.Specification

class LinkStateSpec extends Specification {

	def "host A (newer layout, nested): two ports up at 10 Gb/s, one down with no speed"() {
		when:
		def ports = LinkState.parse(Fixtures.text(Fixtures.A, 'ports.txt'))

		then:
		ports*.name == ['ens34', 'ens35', 'ens38']
		ports*.state == ['up', 'up', 'down']
		ports*.speedMbps == [10000, 10000, null]
	}

	def "host B (older layout, physical): four onboard ports down, four 10 Gb/s ports up"() {
		when:
		def ports = LinkState.parse(Fixtures.text(Fixtures.B, 'ports.txt'))

		then:
		ports.size() == 8
		ports.findAll { it.state == 'down' }*.name == ['eno1', 'eno2', 'eno3', 'eno4']
		ports.findAll { it.state == 'up' }*.name == ['eno5np0', 'eno6np1', 'ens1f0np0', 'ens1f1np1']
		ports.findAll { it.state == 'up' }*.speedMbps.every { it == 10000 }
		ports.findAll { it.state == 'down' }*.speedMbps.every { it == null }
	}

	def "a driver that reports -1 or unknown speed gives no speed"() {
		expect:
		LinkState.parse('eth0 up -1 Mb\neth1 up 4294967295 Mb\n')*.speedMbps == [null, null]
	}

	def "lines that are not port lines, bad names and duplicates are skipped"() {
		given:
		String out = '''sh: 1: cannot open
* Mb
bad;name up 1000 Mb
ens1 up 1000 Mb
ens1 down  Mb
averyveryverylongname up 1000 Mb
'''
		when:
		def ports = LinkState.parse(out)

		then:
		ports*.name == ['ens1']
		ports[0].state == 'up'
	}

	def "empty or null output gives no ports"() {
		expect:
		LinkState.parse(null).isEmpty()
		LinkState.parse('').isEmpty()
	}

	def "a strange state word is kept only when it looks like an operstate"() {
		expect:
		LinkState.parse('ens1 lowerlayerdown  Mb')[0].state == 'lowerlayerdown'
		LinkState.parse('ens1 UP! 1000 Mb')[0].state == 'unknown'
	}
}
