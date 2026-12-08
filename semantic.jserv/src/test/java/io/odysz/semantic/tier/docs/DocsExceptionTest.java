package io.odysz.semantic.tier.docs;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import io.odysz.anson.Anson;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.AnsonMsg.MsgCode;
import io.odysz.semantic.jprotocol.AnsonMsg.Port;
import io.odysz.semantic.jprotocol.AnsonResp;
import io.odysz.semantics.x.SemanticException;

/**
 * A coded rejection replied as AnSession does,
 * <pre>err(MsgCode.ext, e.toBlock())</pre>
 * and rebuilt as a clients does, e.g. anclient.java's HttpServClient.post().
 */
class DocsExceptionTest {
	static {
		AnsonMsg.understandPorts(Port.session);
	}

	@Test
	void testReplyRebuild() throws Exception {
		DocsException e = new DocsException(DocsException.DeviceUnknown, "X0001", "zsu");

		// server, ServPort.err(MsgCode.ext, e.toBlock())
		AnsonMsg<AnsonResp> reply = new AnsonMsg<AnsonResp>(Port.session, MsgCode.ext);
		reply.body(new AnsonResp(reply, e.toBlock()));
		String json = reply.toBlock();

		// client
		@SuppressWarnings("unchecked")
		AnsonMsg<AnsonResp> x = (AnsonMsg<AnsonResp>) Anson.fromJson(json);
		assertEquals(MsgCode.ext, x.code());

		String m = Anson.unescape(x.body(0).msg());
		assertTrue(m.contains("\"excode\": 82"), m);

		SemanticException rebuilt = (SemanticException) Anson.fromJson(m);
		assertTrue(rebuilt instanceof DocsException);
		assertEquals(DocsException.DeviceUnknown, rebuilt.excode());
		assertEquals(DocsException.DeviceUnknown, ((DocsException) rebuilt).code());
		assertArrayEquals(new String[] {"X0001", "zsu"}, ((DocsException) rebuilt).reasons());
		assertEquals("zsu", ((DocsException) rebuilt).reason(1));
		assertNull(((DocsException) rebuilt).reason(2));
		assertEquals("DocsException 82: X0001, zsu", rebuilt.getMessage());
	}

	@Test
	void testNoReasons() throws Exception {
		DocsException e = new DocsException(DocsException.UpgradeClient);
		DocsException rebuilt = (DocsException) Anson.fromJson(e.toBlock());
		assertEquals(DocsException.UpgradeClient, rebuilt.code());
		assertEquals(0, rebuilt.reasons().length);
	}
}
