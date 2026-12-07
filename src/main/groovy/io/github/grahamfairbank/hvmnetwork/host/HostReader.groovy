package io.github.grahamfairbank.hvmnetwork.host

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.TaskResult
import groovy.util.logging.Slf4j
import io.github.grahamfairbank.hvmnetwork.Safe
import io.github.grahamfairbank.hvmnetwork.parse.CaptureFrame
import io.github.grahamfairbank.hvmnetwork.parse.HostSnapshot
import io.github.grahamfairbank.hvmnetwork.parse.Neighbor

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs the fixed host commands ({@link HostCommands}) through Morpheus's own connection to each host
 * ({@code MorpheusContext.executeCommandOnServer(server, command)}: the Morpheus agent, as root).
 *
 * Limits, so no user can make the plugin flood hosts or tie up the manager:
 * <ul>
 * <li>one plugin-wide pool of {@link #WORKERS} threads runs every host command (bounded queue);</li>
 * <li>at most one snapshot per host is in flight; later requests join it (single flight);</li>
 * <li>a snapshot younger than {@link #MIN_AGE_MS} is reused even when the user asks for a fresh one, and younger than
 *     {@link #CACHE_MS} unless they do;</li>
 * <li>a request waits at most {@link #REQUEST_DEADLINE_MS} in total: hosts still reading are reported as such and
 *     their result is cached for the next request;</li>
 * <li>captures and blinks run in the background, one at a time per port, and at most {@link #MAX_ACTIONS} at once.</li>
 * </ul>
 * Error text from Morpheus or the host is logged, never shown: the page gets a fixed phrase.
 */
@Slf4j
class HostReader {

	static final long CACHE_MS = 60_000L
	static final long MIN_AGE_MS = 10_000L
	static final long REQUEST_DEADLINE_MS = 30_000L
	static final int WORKERS = 4
	static final int MAX_ACTIONS = 8
	static final int MAX_OUTPUT = 256 * 1024
	static final int BLINK_SECONDS = 60
	/** A capture result is shown for this long, then the port goes back to the daemon or listener. */
	static final long CAPTURE_KEEP_MS = 30 * 60_000L

	final MorpheusContext morpheus
	/** Host id to the last finished snapshot reading: [hostId, hostName, ok, readAt, ms, snapshot, error]. */
	final Map<Long, Map> snapshots = new ConcurrentHashMap<>()
	final Map<Long, CompletableFuture<Map>> inFlight = new ConcurrentHashMap<>()
	/** "hostId|port" to the last capture: [state running|done, protocol, heard, neighbor, startedAt, readAt, error]. */
	final Map<String, Map> captures = new ConcurrentHashMap<>()
	/** "hostId|port" to the blink in progress: [user, startedAt, until]. */
	final Map<String, Map> blinks = new ConcurrentHashMap<>()
	final ExecutorService pool
	/** Captures and blinks hold a thread for up to 75 s, so they have their own pool and can't starve readings. */
	final ExecutorService actionPool
	Closure<Long> clock = { System.currentTimeMillis() }

	HostReader(MorpheusContext morpheus) {
		this.morpheus = morpheus
		AtomicInteger n = new AtomicInteger()
		ThreadFactory tf = { Runnable r -> Thread t = new Thread(r, "hvm-network-host-${n.incrementAndGet()}"); t.daemon = true; t } as ThreadFactory
		this.pool = new ThreadPoolExecutor(WORKERS, WORKERS, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(256), tf)
		((ThreadPoolExecutor) pool).allowCoreThreadTimeOut(true)
		AtomicInteger a = new AtomicInteger()
		ThreadFactory af = { Runnable r -> Thread t = new Thread(r, "hvm-network-action-${a.incrementAndGet()}"); t.daemon = true; t } as ThreadFactory
		this.actionPool = new ThreadPoolExecutor(MAX_ACTIONS, MAX_ACTIONS, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(MAX_ACTIONS), af)
		((ThreadPoolExecutor) actionPool).allowCoreThreadTimeOut(true)
	}

	void shutdown() {
		try { pool.shutdownNow() } catch (Throwable ignored) {}
		try { actionPool.shutdownNow() } catch (Throwable ignored) {}
		snapshots.clear()
		inFlight.clear()
		captures.clear()
		blinks.clear()
	}

	/** Reads each host (or reuses a recent reading). Never waits longer than {@link #REQUEST_DEADLINE_MS} in total. */
	List<Map> read(List<ComputeServer> hosts, boolean fresh) {
		long now = clock.call()
		Map<Long, CompletableFuture<Map>> wait = [:]
		List<Map> out = []
		hosts.each { ComputeServer h ->
			Map cached = snapshots.get(h.id)
			long age = cached ? now - (cached.readAt as Long) : Long.MAX_VALUE
			if (cached && (age < MIN_AGE_MS || (!fresh && age < CACHE_MS))) {
				out << status(cached, now, true)
			} else {
				wait[h.id] = start(h)
			}
		}
		long deadline = now + REQUEST_DEADLINE_MS
		wait.each { Long id, CompletableFuture<Map> f ->
			long left = Math.max(1L, deadline - clock.call())
			ComputeServer h = hosts.find { it.id == id }
			try {
				out << status(f.get(left, TimeUnit.MILLISECONDS), clock.call(), false)
			} catch (TimeoutException e) {
				out << [hostId: id, hostName: Safe.str { h?.name }, ok: false, pending: true, error: 'Still reading this host. Read again in a moment.']
			} catch (Throwable e) {
				out << [hostId: id, hostName: Safe.str { h?.name }, ok: false, error: 'The reading failed.']
			}
		}
		return out.sort { (it.hostName ?: '') as String }
	}

	/** The cached readings of these hosts, never a command. Host id to reading (with its snapshot object). */
	Map<Long, Map> cached(List<ComputeServer> hosts) {
		Map<Long, Map> out = [:]
		hosts.each { ComputeServer h -> Map r = snapshots.get(h.id); if (r) out[h.id] = r }
		return out
	}

	/** Joins the read in flight for this host, or starts one on the plugin pool. */
	CompletableFuture<Map> start(ComputeServer host) {
		return inFlight.computeIfAbsent(host.id) { Long id ->
			CompletableFuture<Map> f
			try {
				f = CompletableFuture.supplyAsync({ -> readSnapshot(host) } as java.util.function.Supplier<Map>, pool)
			} catch (java.util.concurrent.RejectedExecutionException busy) {
				f = CompletableFuture.completedFuture([hostId: host.id, hostName: Safe.str { host.name }, ok: false, error: 'Too many host readings in progress. Try again shortly.', readAt: clock.call()] as Map)
			}
			f.whenComplete { r, t -> inFlight.remove(id) }
			return f
		}
	}

	Map readSnapshot(ComputeServer host) {
		long t0 = clock.call()
		Map r = [hostId: host.id, hostName: Safe.str { host.name }]
		try {
			String out = exec(host, HostCommands.SNAPSHOT, HostCommands.timeoutMs(HostCommands.SNAPSHOT))
			HostSnapshot s = HostSnapshot.parse(out)
			r.ok = !s.ports.isEmpty() || s.complete
			r.snapshot = s
			if (s.ports.isEmpty()) r.note = 'The host returned no physical ports.'
			if (s.problems) log.info("hvm-network: host ${host.id} reading: could not parse ${s.problems.join(', ')}")
			if (!s.complete) log.info("hvm-network: host ${host.id} reading stopped early")
		} catch (Throwable t) {
			r.ok = false
			r.error = publicError(t)
			log.info("hvm-network: reading host ${host.id} failed: ${oneLine(rootMessage(t))}")
		}
		long done = clock.call()
		r.ms = done - t0
		r.readAt = done
		snapshots.merge(host.id, r) { Map old, Map nu -> ((nu.readAt as Long) >= (old.readAt as Long)) ? nu : old }
		return r
	}

	/** The physical ports of the host's last reading: the only names a capture or blink may take. */
	Set<String> knownPorts(Long hostId) {
		HostSnapshot s = snapshots.get(hostId)?.snapshot as HostSnapshot
		return (s?.ports?.collect { it.name } ?: []) as Set<String>
	}

	/**
	 * Starts a short LLDP or CDP capture on one port in the background ([ok, error]). One at a time per port; the
	 * port must be a physical port from the host's own last reading.
	 */
	Map startCapture(ComputeServer host, String port, String protocol, String user) {
		if (!(protocol in ['lldp', 'cdp'])) return [ok: false, error: 'Unknown capture type.']
		Set<String> ports = knownPorts(host.id)
		if (!ports.contains(port)) return [ok: false, error: 'Read the host first; that port is not in its last reading.']
		String key = "${host.id}|${port}".toString()
		Map cur = captures.get(key)
		if (cur?.state == 'running') return [ok: true, already: true]
		if (actionsRunning() >= MAX_ACTIONS) return [ok: false, error: 'Too many captures or blinks running. Try again shortly.']
		String cmd = protocol == 'lldp' ? HostCommands.captureLldp(port, ports) : HostCommands.captureCdp(port, ports)
		Map state = [state: 'running', protocol: protocol, startedAt: clock.call()]
		captures.put(key, state)
		log.info("hvm-network: AUDIT capture ${protocol} on host ${host.id} port ${port} by ${user}")
		try {
			actionPool.submit({ ->
				Map done = [state: 'done', protocol: protocol, startedAt: state.startedAt]
				try {
					String out = exec(host, cmd, HostCommands.timeoutMs(cmd), true)
					String refused = noRoot(out)
					if (refused) {
						done.error = refused
						log.info("hvm-network: capture on host ${host.id} port ${port} could not run: ${oneLine(out)}")
					}
					Neighbor n = refused ? null : CaptureFrame.parse(out, port)
					done.heard = n != null
					if (n) done.neighbor = n
				} catch (Throwable t) {
					done.error = publicError(t)
					log.info("hvm-network: capture on host ${host.id} port ${port} failed: ${oneLine(rootMessage(t))}")
				}
				done.readAt = clock.call()
				captures.put(key, done)
			} as Runnable)
		} catch (java.util.concurrent.RejectedExecutionException busy) {
			captures.remove(key)
			return [ok: false, error: 'Too many host readings in progress. Try again shortly.']
		}
		return [ok: true]
	}

	/** The capture state for each port of a host, newest only, dropping old results. */
	Map<String, Map> capturesFor(Long hostId) {
		long now = clock.call()
		Map<String, Map> out = [:]
		captures.each { String k, Map v ->
			int bar = k.indexOf('|')
			if (k.substring(0, bar) != hostId.toString()) return
			if (v.state == 'done' && now - (v.readAt as Long) > CAPTURE_KEEP_MS) return
			out[k.substring(bar + 1)] = v
		}
		return out
	}

	/** Blinks a port's light for {@link #BLINK_SECONDS} in the background. One at a time per port. Audit-logged. */
	Map startBlink(ComputeServer host, String port, String user) {
		Set<String> ports = knownPorts(host.id)
		if (!ports.contains(port)) return [ok: false, error: 'Read the host first; that port is not in its last reading.']
		String key = "${host.id}|${port}".toString()
		long now = clock.call()
		Map cur = blinks.get(key)
		if (cur && (cur.until as Long) > now) return [ok: true, already: true, until: cur.until]
		if (actionsRunning() >= MAX_ACTIONS) return [ok: false, error: 'Too many captures or blinks running. Try again shortly.']
		String cmd = HostCommands.blink(port, BLINK_SECONDS, ports)
		Map b = [user: user, startedAt: now, until: now + BLINK_SECONDS * 1000L]
		blinks.put(key, b)
		log.info("hvm-network: AUDIT blink on host ${host.id} (${Safe.str { host.name }}) port ${port} for ${BLINK_SECONDS} s by ${user}")
		try {
			actionPool.submit({ ->
				try {
					String out = exec(host, cmd, HostCommands.timeoutMs(cmd), true)
					// ethtool exits by itself after the blink; any text it prints is a refusal.
					if (out?.trim()) {
						b.error = blinkRefusal(out)
						b.until = clock.call()
						log.info("hvm-network: blink on host ${host.id} port ${port} refused: ${oneLine(out)}")
					}
				} catch (Throwable t) {
					b.error = publicError(t)
					b.until = clock.call()
					log.info("hvm-network: blink on host ${host.id} port ${port} failed: ${oneLine(rootMessage(t))}")
				}
			} as Runnable)
		} catch (java.util.concurrent.RejectedExecutionException busy) {
			blinks.remove(key)
			return [ok: false, error: 'Too many host readings in progress. Try again shortly.']
		}
		return [ok: true, until: b.until]
	}

	static final String NO_ROOT = 'The Morpheus agent on this host has no root rights (sudo), which this needs.'

	/** A capture or blink that could not run at all, from its output; null when it ran. */
	static String noRoot(String out) {
		String m = (out ?: '').toLowerCase()
		return (m.contains('sudo:') || m.contains('operation not permitted') || m.contains("you don't have permission")) ? NO_ROOT : null
	}

	static String blinkRefusal(String out) {
		String m = out.toLowerCase()
		if (m.contains('not supported')) return "This port's driver can't blink its light."
		if (m.contains('password is required') || m.contains('not in the sudoers') || m.contains('not permitted')) return NO_ROOT
		if (m.contains('no such device')) return 'The port is gone from the host.'
		return 'The host refused to blink this port.'
	}

	/** Ports of a host blinking now: port to [until, error]. */
	Map<String, Map> blinksFor(Long hostId) {
		long now = clock.call()
		Map<String, Map> out = [:]
		blinks.each { String k, Map v ->
			int bar = k.indexOf('|')
			if (k.substring(0, bar) != hostId.toString()) return
			if ((v.until as Long) > now || (v.error && now - (v.until as Long) < 120_000L)) out[k.substring(bar + 1)] = [until: v.until, error: v.error]
		}
		return out
	}

	int actionsRunning() {
		long now = clock.call()
		return captures.values().count { it.state == 'running' } + blinks.values().count { (it.until as Long) > now }
	}

	/** One command on the host, waiting at most timeoutMs; stdout comes back in data (else output). Runs on the pool. */
	String exec(ComputeServer host, String command, long timeoutMs, boolean anyExit = false) {
		TaskResult tr = morpheus.executeCommandOnServer(host, command).timeout(timeoutMs, TimeUnit.MILLISECONDS).blockingGet()
		String out = (Safe.str { tr?.data } ?: Safe.str { tr?.output } ?: '')
		// Captures end with exit 124 (timeout) when nothing was heard: that's an answer, not a failure.
		if (Safe.get { tr?.success } != Boolean.TRUE && !(anyExit && out)) {
			throw new HostCommandFailed((Safe.str { tr?.error } ?: Safe.str { tr?.msg } ?: "exit code ${Safe.str { tr?.exitCode } ?: '?'}") as String)
		}
		return out.length() > MAX_OUTPUT ? out.substring(0, MAX_OUTPUT) : out
	}

	static class HostCommandFailed extends RuntimeException {
		HostCommandFailed(String m) { super(m) }
	}

	/** What the page may show: a fixed phrase per kind of failure. The detail goes to the Morpheus log only. */
	static String publicError(Throwable t) {
		Throwable c = root(t)
		if (c instanceof TimeoutException) return 'The host did not answer in time.'
		String m = (c.message ?: '').toLowerCase()
		if (m.contains('agent')) return 'Morpheus could not reach the host through its agent.'
		if (c instanceof HostCommandFailed) return 'The command failed on the host.'
		return 'The reading failed.'
	}

	static Throwable root(Throwable t) {
		Throwable c = t
		int guard = 0
		while (c.cause != null && c.cause != c && guard++ < 10) c = c.cause
		return c
	}

	static String rootMessage(Throwable t) {
		Throwable c = root(t)
		return "${c.class.simpleName}: ${c.message ?: ''}"
	}

	static String oneLine(String s) {
		String v = (s ?: '').replaceAll(/[\r\n\t]+/, ' ').trim()
		return v.length() > 300 ? v.substring(0, 300) + '…' : v
	}

	/** A reading's status as sent to the page (no snapshot): ok, error, its age from the server's clock. */
	static Map status(Map r, long now, boolean cached) {
		Map v = [hostId: r.hostId, hostName: r.hostName, ok: r.ok, cached: cached]
		if (r.error) v.error = r.error
		if (r.note) v.note = r.note
		if (r.readAt != null) v.ageMs = Math.max(0L, now - (r.readAt as Long))
		return v
	}
}
