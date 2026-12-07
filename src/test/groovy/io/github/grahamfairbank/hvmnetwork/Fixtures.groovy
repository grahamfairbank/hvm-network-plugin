package io.github.grahamfairbank.hvmnetwork

/** Reads saved host output from src/test/resources/fixtures (masked real captures, see fixtures/README.md). */
class Fixtures {
	static final String A = 'host-a-newer-layout-nested'
	static final String B = 'host-b-older-layout-physical'
	/** The lab's production-like fabric: Morpheus 9.1 bonded virtual switches, two leaf switches with LLDP (and CDP). */
	static final String C = 'host-c-bonded-leaf-fabric'

	static String text(String host, String file) {
		URL u = Fixtures.getResource("/fixtures/${host}/${file}")
		assert u != null: "missing fixture ${host}/${file}"
		return u.getText('UTF-8')
	}
}
