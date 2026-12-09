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
 * A coded rejection replied as AnSession does, with the exception in the reply,
 * <pre>errx(MsgCode.ext, e)</pre>
 * and rebuilt by a client's single parse of the reply, e.g. anclient.java's HttpServClient.post().
 */
class DocsExceptionTest {
	static {
		AnsonMsg.understandPorts(Port.session);
	}

	@Test
	void testReplyEx() throws Exception {
		DocsException e = new DocsException(DocsException.DeviceUnknown, "X0001", "zsu");

		// server, ServPort.errx(MsgCode.ext, e)
		AnsonMsg<AnsonResp> reply = new AnsonMsg<AnsonResp>(Port.session, MsgCode.ext);
		reply.body(new AnsonResp(reply).ex(e));
		String json = reply.toBlock();
		assertTrue(json.contains("\"ex\": {\"type\": \"io.odysz.semantic.tier.docs.DocsException\""), json);

		// client, one parse
		@SuppressWarnings("unchecked")
		AnsonMsg<AnsonResp> x = (AnsonMsg<AnsonResp>) Anson.fromJson(json);
		assertEquals(MsgCode.ext, x.code());

		SemanticException rebuilt = x.body(0).ex();
		assertTrue(rebuilt instanceof DocsException);
		assertEquals(DocsException.DeviceUnknown, rebuilt.excode());
		assertArrayEquals(new String[] {"X0001", "zsu"}, ((DocsException) rebuilt).reasons());
		assertEquals("DocsException 82: X0001, zsu", rebuilt.getMessage());

		// the message, for clients not knowing AnsonResp.ex
		assertEquals("DocsException 82: X0001, zsu\n" + AnsonResp.ex_note, Anson.unescape(x.body(0).msg()));
	}

	/** Not a DocsException, e.g. DocUser's "Device ... is not registered", replied with exSession. */
	@Test
	void testReplySemanticEx() throws Exception {
		AnsonMsg<AnsonResp> reply = new AnsonMsg<AnsonResp>(Port.session, MsgCode.exSession);
		reply.body(new AnsonResp(reply).ex(new SemanticException("Device %s is not registered.", "X0001")));

		@SuppressWarnings("unchecked")
		AnsonMsg<AnsonResp> x = (AnsonMsg<AnsonResp>) Anson.fromJson(reply.toBlock());
		assertEquals(MsgCode.exSession, x.code());
		assertEquals(SemanticException.class, x.body(0).ex().getClass());
		assertEquals("Device X0001 is not registered.\n" + AnsonResp.ex_note, Anson.unescape(x.body(0).msg()));
	}

	@Test
	void testNoReasons() throws Exception {
		DocsException e = new DocsException(DocsException.UpgradeClient);
		DocsException rebuilt = (DocsException) Anson.fromJson(e.toBlock());
		assertEquals(DocsException.UpgradeClient, rebuilt.code());
		assertEquals(0, rebuilt.reasons().length);
	}
}
