package io.odysz.semantic.jprotocol;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import io.odysz.semantic.jprotocol.AnsonMsg.Port;

class JServUrlTest {

	@Test
	void testValid() {
		JProtocol.setup("root-path", Port.echo);
		assertFalse(JServUrl.valid("http://127.0.0.1"));
		assertFalse(JServUrl.valid("http//127.0.0.1"));
		assertFalse(JServUrl.valid("https://127.0.0.1/tank"));
		assertFalse(JServUrl.valid("https://127.0.0.1:8964/tank"));
		assertFalse(JServUrl.valid("https://127.0.0.1/root-path"));
		assertTrue(JServUrl.valid("https://127.0.0.1:8964/root-path"));
		assertTrue(JServUrl.valid("https://127.0.0.1:1984/root-path"));
		assertTrue(JServUrl.valid("http://127.0.0.1:1984/root-path"));
		assertTrue(JServUrl.valid("http://127.0.0.1:1984/root-path/link.serv"));
		assertTrue(JServUrl.valid("http://127.0.0.1:1984/root-path/echo.less"));

		assertFalse(JServUrl.valid("http://?:?/root-path"));
		assertFalse(JServUrl.valid("http://--:8964/root-path"));
		assertFalse(JServUrl.valid("http://[]:[]/root-path"));
		assertTrue(JServUrl.valid("http://[::3]:8964/root-path"));
		assertTrue(JServUrl.valid("http://[::3]:8964/root-path/echo.less"));
	}


	/**
	 * The url's root is never kept in subpaths, the same as semantics.py3's JServUrl.
	 * @since 1.6.2
	 */
	@Test
	void testParse() {
		JProtocol album = new JProtocol("jserv-album");

		assertEquals("http://127.0.0.1:8964/jserv-album",
			new JServUrl(album).jserv("http://127.0.0.1:8964/jserv-album", "t").jserv());
		assertEquals("https://127.0.0.1:8964/jserv-album/a/b",
			new JServUrl(album).jserv("https://127.0.0.1:8964/jserv-album/a/b", "t").jserv());

		// no path: the protocol's root
		assertEquals("http://localhost:1984/jserv-album",
			new JServUrl(album).jserv("http://localhost:1984", "t").jserv());

		// another root: warned, the protocol's root, not both
		assertEquals("http://127.0.0.1:8964/jserv-album/a",
			new JServUrl(album).jserv("http://127.0.0.1:8964/other/a", "t").jserv());
	}
}
