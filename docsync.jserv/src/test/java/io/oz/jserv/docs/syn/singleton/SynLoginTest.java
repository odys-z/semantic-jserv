package io.oz.jserv.docs.syn.singleton;

import static io.odysz.common.Utils.awaitAll;
import static io.odysz.common.Utils.waiting;
import static io.odysz.semantic.meta.SemanticTableMeta.setupSqliTables;
import static io.oz.jserv.docs.syn.singleton.SynodetierJoinTest.X;
import static io.oz.jserv.docs.syn.singleton.SynodetierJoinTest.Y;
import static io.oz.jserv.docs.syn.singleton.SynodetierJoinTest.jetties;
import static io.oz.jserv.docs.syn.singleton.SynodetierJoinTest.slava;
import static io.oz.jserv.docs.syn.singleton.SynodetierJoinTest.syrskyi;
import static io.oz.jserv.docs.syn.singleton.SynotierJettyApp.zsu;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.odysz.jclient.SessionClient;
import io.odysz.semantic.jserv.x.SsException;
import io.odysz.semantic.tier.docs.DeviceTableMeta;
import io.odysz.semantics.x.SemanticException;
import io.oz.jserv.docs.syn.DocUser;
import io.oz.jserv.docs.syn.SynDomanager;

/**
 * The three kinds of login, see AnSessionReq.A#login, #registLogin and #synLogin,
 * against synode X, with DocUser checking devices in X's domain, as jserv-album does:
 *
 * <ol>
 * <li>Y joins X, logging in with syn_login before X knows Y: accepted;</li>
 * <li>a legacy synode, logging in with login and its synode id as the device: rejected,
 *     telling to upgrade the domain's synodes together;</li>
 * <li>a synode with syn_login: accepted;</li>
 * <li>an old client with an unregistered device id: rejected, telling to upgrade the client;</li>
 * <li>a web client, without a device: accepted.</li>
 * </ol>
 *
 * Device registration with regist_login is tested end-to-end by
 * Anclient/examples/example.android/albumtier E2EPushTest.
 *
 * @since 0.3.7
 */
class SynLoginTest {

	/** a_users of the test volumes, see src/test/res/v-0/dictionary.json */
	static final String webuser = "ody";
	static final String webpswd = "8964";

	@BeforeAll
	static void init() throws Exception {
		SynodetierJoinTest.init();
	}

	@AfterAll
	static void reset() throws Exception {
		DocUser.syndomx(null);
	}

	@Test
	void testLegacyLogin() throws Exception {
		SynotierJettyApp hub = jetties[X];
		SynDomanager xmngr = hub.syngleton().domanager(zsu);
		String ysynode = jetties[Y].syngleton().domanager(zsu).synode;
		String xjserv  = hub.jserv();
		String xsys    = "/sys/" + xmngr.synode;

		// doc_devices is not a syntity of the test volumes
		setupSqliTables(xmngr.synconn, false, new DeviceTableMeta(xmngr.synconn));
		DocUser.syndomx(xmngr);

		// 1. Y joins X, with syn_login
		boolean[] lights = new boolean[] {true, false, false};
		waiting(lights, Y);
		new SynodetierJoinTest().joinby(lights, X, Y);
		awaitAll(lights, -1);
		assertTrue(xmngr.nv().containsKey(ysynode), "X doesn't know Y after joining.");

		// 2. a legacy synode: login with its synode id
		SemanticException ex = assertThrows(SemanticException.class, () ->
			SessionClient.loginWithUri(xjserv, xsys, syrskyi, slava, ysynode));
		assertTrue(ex.getMessage().contains("legacy login"), ex.getMessage());

		// 3. syn_login
		SessionClient peer = SessionClient.synLogin(xjserv, xsys, syrskyi, slava, ysynode);
		assertEquals(ysynode, peer.ssInfo().device);

		// 4. an old client, with an unregistered device id
		ex = assertThrows(SemanticException.class, () ->
			SessionClient.loginWithUri(xjserv, xsys, webuser, webpswd, "legacy-device"));
		assertTrue(ex.getMessage().contains("not registered"), ex.getMessage());

		// 5. a web client, without a device
		SessionClient web = SessionClient.loginWithUri(xjserv, xsys, webuser, webpswd);
		assertTrue(web.ssInfo() != null);
	}
}
