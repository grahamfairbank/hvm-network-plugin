package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.AbstractClusterTabProvider
import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Account
import com.morpheusdata.model.ComputeServerGroup
import com.morpheusdata.model.User
import com.morpheusdata.views.HTMLResponse
import com.morpheusdata.views.ViewModel
import groovy.util.logging.Slf4j

/**
 * "Network topology" tab on HVM cluster pages. show() and renderTemplate() make no service calls, so the tab never
 * slows the page: it renders an empty shell that hvm-network.js fills from the plugin's routes.
 */
@Slf4j
class HvmNetworkClusterTabProvider extends AbstractClusterTabProvider {

	HvmNetworkPlugin plugin
	MorpheusContext morpheus

	HvmNetworkClusterTabProvider(HvmNetworkPlugin plugin, MorpheusContext morpheus) {
		this.plugin = plugin
		this.morpheus = morpheus
	}

	@Override Plugin getPlugin() { plugin }
	@Override MorpheusContext getMorpheus() { morpheus }
	@Override String getCode() { 'hvm-network-cluster-tab' }
	@Override String getName() { HvmNetworkPlugin.TAB_NAME }

	@Override
	Boolean show(ComputeServerGroup cluster, User user, Account account) {
		if (cluster?.id == null || !HvmNetworkPlugin.canRead(user)) return false
		if (!Tenancy.mayView(account, Safe.id { cluster.owner?.id })) return false
		return HvmScope.maybeHvmCluster(cluster)
	}

	@Override
	HTMLResponse renderTemplate(ComputeServerGroup cluster) {
		try {
			ViewModel<Map> vm = new ViewModel<>()
			vm.object = [clusterId: cluster?.id, version: plugin?.version ?: 'dev', css: HvmStyle.CSS]
			return getRenderer().renderTemplate('hbs/hvmnet-cluster', vm)
		} catch (Throwable e) {
			log.warn("hvm-network: cluster tab failed: ${e}")
			return HTMLResponse.success('<div>HVM Network Topology could not draw this tab. See the Morpheus log (prefix hvm-network:).</div>')
		}
	}
}
