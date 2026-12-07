package io.github.grahamfairbank.hvmnetwork.host

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.TaskResult
import io.reactivex.rxjava3.core.Single
import spock.lang.Specification
import spock.lang.Timeout

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

import static io.github.grahamfairbank.hvmnetwork.Fixtures.C
import static io.github.grahamfairbank.hvmnetwork.Fixtures.text

class HostReaderSpec extends Specification {

	AtomicInteger runs = new AtomicInteger()
	ConcurrentLinkedQueue<String> commands = new ConcurrentLinkedQueue<>()
	CountDownLatch release = new CountDownLatch(0)
	/** Command to the TaskResult the host gives back; default: the lab host's snapshot. */
	Closure<TaskResult> answer = { String cmd ->
		if (cmd == HostCommands.SNAPSHOT) return new TaskResult(success: true, data: text(C, 'snapshot-host-1.txt'))
		if (cmd.contains('tcpdump') && cmd.contains('0x88cc')) return new TaskResult(success: false, exitCode: '124', data: 'tcpdump: listening on ens39\n0 packets captured\n')
		if (cmd.contains('tcpdump')) return new TaskResult(success: true, data: text(C, 'tcpdump-cdp-capture.txt'))
		if (cmd.contains('--identify')) return new TaskResult(success: true, data: '')
		return new TaskResult(success: false, error: 'unexpected')
	}

	MorpheusContext ctx() {
		return [executeCommandOnServer: { Object... a ->
			Single.fromCallable {
				runs.incrementAndGet()
				commands << (a[1] as String)
				release.await(10, TimeUnit.SECONDS)
				answer.call(a[1] as String)
			}
		}] as MorpheusContext
	}

	static ComputeServer host(Long id) { ComputeServer h = new ComputeServer(name: "host-${id}"); h.id = id; h }

	HostReader reader
	def cleanup() { reader?.shutdown() }

	@Timeout(20)
	def "concurrent requests for one host share one command"() {
		given:
		release = new CountDownLatch(1)
		reader = new HostReader(ctx())
		List<List<Map>> results = Collections.synchronizedList([])
		List<Thread> threads = (1..5).collect { Thread.start { results << reader.read([host(1L)], true) } }

		when:
		Thread.sleep(300)
		release.countDown()
		threads*.join()

		then:
		runs.get() == 1
		results.size() == 5
		results.every { it[0].ok }
		reader.knownPorts(1L).contains('ens39')
	}

	def "a reading is the one fixed snapshot command, and the page gets status only, never host output"() {
		given:
		reader = new HostReader(ctx())

		when:
		Map r = reader.read([host(1L)], false)[0]

		then:
		commands.toList() == [HostCommands.SNAPSHOT]
		r.keySet() == ['hostId', 'hostName', 'ok', 'cached', 'ageMs'] as Set
		reader.cached([host(1L)])[1L].snapshot.bonds.containsKey('hvmup3')
	}

	def "a fresh request within 10 seconds reuses the last reading; after that it reads again"() {
		given:
		long now = 1_000_000L
		reader = new HostReader(ctx())
		reader.clock = { now }

		when:
		reader.read([host(1L)], false)
		now += 5_000L
		Map second = reader.read([host(1L)], true)[0]

		then:
		runs.get() == 1
		second.cached
		second.ageMs == 5_000L

		when:
		now += 6_000L
		reader.read([host(1L)], true)

		then:
		runs.get() == 2
	}

	def "cached never runs a command"() {
		given:
		reader = new HostReader(ctx())

		expect:
		reader.cached([host(1L), host(2L)]) == [:]
		runs.get() == 0
	}

	def "a host that fails is reported with a fixed phrase; the detail stays in the log"() {
		given:
		answer = { String cmd -> new TaskResult(success: false, error: 'Unable to reach server over agent communications\nsecret detail') }
		reader = new HostReader(ctx())

		when:
		Map r = reader.read([host(1L)], false)[0]

		then:
		!r.ok
		r.error == 'Morpheus could not reach the host through its agent.'
		!r.toString().contains('secret')
	}

	@Timeout(20)
	def "captures and blinks take only a port from the host's own last reading"() {
		given:
		reader = new HostReader(ctx())

		expect: 'before any reading'
		!reader.startCapture(host(1L), 'ens39', 'lldp', 'u').ok
		!reader.startBlink(host(1L), 'ens39', 'u').ok

		when:
		reader.read([host(1L)], false)

		then:
		!reader.startCapture(host(1L), 'eth9', 'lldp', 'u').ok
		!reader.startCapture(host(1L), 'ens39', 'stp', 'u').ok
		!reader.startBlink(host(1L), 'ens39;reboot', 'u').ok
		commands.toList() == [HostCommands.SNAPSHOT]
	}

	@Timeout(20)
	def "a CDP capture hears the switch; an LLDP capture that times out says nothing was heard"() {
		given:
		reader = new HostReader(ctx())
		reader.read([host(1L)], false)

		when:
		assert reader.startCapture(host(1L), 'ens40', 'cdp', 'u').ok
		assert reader.startCapture(host(1L), 'ens39', 'lldp', 'u').ok
		waitFor { reader.capturesFor(1L).values().every { it.state == 'done' } }
		Map<String, Map> caps = reader.capturesFor(1L)

		then:
		caps.ens40.heard
		caps.ens40.neighbor.systemName == 'leaf-b'
		caps.ens39.state == 'done'
		!caps.ens39.heard
		!caps.ens39.error
		commands.toList().count { it.contains('tcpdump') } == 2
	}

	@Timeout(20)
	def "blink runs ethtool --identify for 60 seconds; a driver that can't blink says so"() {
		given:
		long now = 1_000_000L
		reader = new HostReader(ctx())
		reader.clock = { now }
		reader.read([host(1L)], false)

		when:
		Map r = reader.startBlink(host(1L), 'ens39', 'u')
		waitFor { commands.size() == 2 }

		then:
		r.ok
		r.until == now + 60_000L
		commands.toList()[1] == HostCommands.blink('ens39', 60, reader.knownPorts(1L))
		reader.blinksFor(1L).ens39.until == now + 60_000L

		when: 'the same port again while it blinks'
		Map again = reader.startBlink(host(1L), 'ens39', 'u')

		then:
		again.already
		commands.size() == 2

		when:
		answer = { String cmd -> new TaskResult(success: false, exitCode: '1', data: 'Cannot identify NIC: Operation not supported\n') }
		reader.startBlink(host(1L), 'ens40', 'u')
		waitFor { reader.blinksFor(1L).ens40?.error }

		then:
		reader.blinksFor(1L).ens40.error == "This port's driver can't blink its light."

		when: 'the agent has no sudo rights'
		answer = { String cmd -> new TaskResult(success: false, exitCode: '1', data: 'sudo: a password is required\n') }
		reader.startBlink(host(1L), 'ens41', 'u')
		waitFor { reader.blinksFor(1L).ens41?.error }

		then:
		reader.blinksFor(1L).ens41.error == HostReader.NO_ROOT
	}

	@Timeout(20)
	def "a capture the host refuses to run says so instead of 'nothing heard'"() {
		given:
		reader = new HostReader(ctx())
		reader.read([host(1L)], false)
		answer = { String cmd -> new TaskResult(success: false, exitCode: '1', data: 'tcpdump: ens39: You don\'t have permission to capture on that device\n') }

		when:
		reader.startCapture(host(1L), 'ens39', 'lldp', 'u')
		waitFor { reader.capturesFor(1L).ens39?.state == 'done' }

		then:
		reader.capturesFor(1L).ens39.error == HostReader.NO_ROOT
		!reader.capturesFor(1L).ens39.heard
	}

	def "per-command timeouts follow the command's own timeout plus 10 seconds"() {
		expect:
		HostCommands.timeoutMs(HostCommands.SNAPSHOT) == 60_000L
		HostCommands.timeoutMs(HostCommands.captureCdp('eth0', ['eth0'])) == 75_000L
		HostCommands.timeoutMs('echo x') == 20_000L
	}

	static void waitFor(Closure<Boolean> c) {
		long end = System.currentTimeMillis() + 10_000L
		while (!c.call()) {
			if (System.currentTimeMillis() > end) throw new AssertionError('timed out waiting')
			Thread.sleep(20)
		}
	}
}
