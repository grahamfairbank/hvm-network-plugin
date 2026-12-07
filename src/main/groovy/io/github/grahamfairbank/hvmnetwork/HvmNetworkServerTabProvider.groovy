package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.AbstractServerTabProvider
import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Account
import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.User
import com.morpheusdata.views.HTMLResponse
import com.morpheusdata.views.ViewModel
import groovy.util.logging.Slf4j

/**
 * "Network topology" tab on server pages: Host ports on an HVM host, VM path on a VM running on one. show() and
 * renderTemplate() make no service calls: the tab is an empty shell that hvm-network.js fills from the routes, which
 * check permission, tenant and that the server is HVM. show() never relies on the account argument: Morpheus passes
 * null there for server tabs (found by the owner's VM Tune-Up plugin, and again here on 9.1.0.1).
 */
@Slf4j
class HvmNetworkServerTabProvider extends AbstractServerTabProvider {

	HvmNetworkPlugin plugin
	MorpheusContext morpheus

	HvmNetworkServerTabProvider(HvmNetworkPlugin plugin, MorpheusContext morpheus) {
		this.plugin = plugin
		this.morpheus = morpheus
	}

	@Override Plugin getPlugin() { plugin }
	@Override MorpheusContext getMorpheus() { morpheus }
	@Override String getCode() { 'hvm-network-server-tab' }
	@Override String getName() { HvmNetworkPlugin.TAB_NAME }

	@Override
	Boolean show(ComputeServer server, User user, Account account) {
		if (server?.id == null || !HvmNetworkPlugin.canRead(user)) return false
		return view(server) != null
	}

	/** host, vm, or null: from the server as given, no service call. */
	static String view(ComputeServer server) {
		if (HvmScope.isHvmHost(server)) return 'host'
		return HvmScope.maybeHvmVm(server) ? 'vm' : null
	}

	@Override
	HTMLResponse renderTemplate(ComputeServer server) {
		try {
			ViewModel<Map> vm = new ViewModel<>()
			vm.object = [serverId: server?.id, view: view(server) ?: 'vm', version: plugin?.version ?: 'dev', css: HvmStyle.CSS]
			return getRenderer().renderTemplate('hbs/hvmnet-server', vm)
		} catch (Throwable e) {
			log.warn("hvm-network: server tab failed: ${e}")
			return HTMLResponse.success('<div>HVM Network Topology could not draw this tab. See the Morpheus log (prefix hvm-network:).</div>')
		}
	}
}
