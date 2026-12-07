package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Permission
import com.morpheusdata.model.User
import com.morpheusdata.views.HandlebarsRenderer
import groovy.util.logging.Slf4j
import io.github.grahamfairbank.hvmnetwork.host.HostReader

/**
 * HVM Network Topology: a read-only view of the network inside one HVM (HPE Virtual Machine) cluster in HPE Morpheus.
 *
 * v0.1: four screens (design brief v0.6, mockups v0.6). On the cluster page, Network topology (VLAN lanes across
 * hosts, uplinks, VMs) and Compare hosts; on a host page, Host ports (link, speed, cable, upstream switch, blink); on a
 * VM page, VM path (NICs, VLANs, uplink, physical ports, where the VM can run). Data comes from Morpheus's inventory
 * (virtual switches need Morpheus 9.1) and one fixed read-only reading per host over Morpheus's own connection.
 *
 * Community project: not affiliated with, endorsed or supported by HPE.
 */
@Slf4j
class HvmNetworkPlugin extends Plugin {

	static final String CODE = 'hvm-network'
	static final String NAME = 'HVM Network Topology'
	static final String TAB_NAME = 'Network topology'
	/** Read: view the tabs, filter, search, compare. Includes the read-only host readings. */
	static final String READ_PERMISSION = 'hvm-network-read'
	/** Operate: Read plus blink a port's light (v0.1). */
	static final String OPERATE_PERMISSION = 'hvm-network-operate'

	private HostReader hostReader
	private InventoryCache inventoryCache

	@Override
	String getCode() { CODE }

	/** Shared by the routes so they share its cache. Creating it starts no thread. */
	synchronized HostReader hostReader(MorpheusContext context) {
		if (hostReader == null || !hostReader.morpheus.is(context)) {
			hostReader?.shutdown()
			hostReader = new HostReader(context)
		}
		return hostReader
	}

	synchronized InventoryCache inventoryCache() {
		if (inventoryCache == null) inventoryCache = new InventoryCache()
		return inventoryCache
	}

	@Override
	void initialize() {
		this.setName(NAME)
		this.setDescription('Unofficial community plugin (not an HPE product): read-only network topology of HVM clusters')
		this.setAuthor('hvm-network community project')
		this.setPermissions([
			new Permission('HVM Network Topology: Read', READ_PERMISSION, [Permission.AccessType.none, Permission.AccessType.read]),
			new Permission('HVM Network Topology: Operate (blink light, LLDP and CDP capture)', OPERATE_PERMISSION, [Permission.AccessType.none, Permission.AccessType.full])
		])
		this.registerProvider(new HvmNetworkClusterTabProvider(this, morpheus))
		this.registerProvider(new HvmNetworkServerTabProvider(this, morpheus))
		this.registerProvider(new HvmNetworkUiLoaderProvider(this, morpheus))
		// A plugin with a controller must bring its own renderer, or the Plugin API fails to load it
		// (DynamicTemplateLoader; found in com-morpheus-plugin on 1.4.1). The providers build their own renderers either way.
		this.setRenderer(new HandlebarsRenderer('renderer', this.getClassLoader() ?: this.class.classLoader))
		// Routes are dispatched from getControllers(); registerProvider() doesn't fill it.
		this.setControllers([new HvmNetworkController(this, morpheus)])
	}

	@Override
	synchronized void onDestroy() {
		try { hostReader?.shutdown() } catch (Throwable ignored) {}
		try { inventoryCache?.shutdown() } catch (Throwable ignored) {}
		hostReader = null
		inventoryCache = null
	}

	/** The user's level for a plugin permission: 'none', 'read', 'full' or null when the role doesn't have it. */
	static String level(User user, String code) {
		try {
			return user?.permissions?.get(code) as String
		} catch (Throwable ignored) {
			return null
		}
	}

	static boolean canRead(User user) {
		return level(user, READ_PERMISSION) in ['read', 'full'] || canOperate(user)
	}

	static boolean canOperate(User user) {
		return level(user, OPERATE_PERMISSION) == 'full'
	}
}
