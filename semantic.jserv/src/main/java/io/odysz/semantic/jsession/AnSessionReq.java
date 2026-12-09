package io.odysz.semantic.jsession;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.HashMap;

import io.odysz.anson.AnsonCtor;
import io.odysz.common.AESHelper2;
import io.odysz.common.LangExt;
import io.odysz.semantic.jprotocol.AnsonBody;
import io.odysz.semantic.jprotocol.AnsonMsg;
import io.odysz.semantic.jprotocol.AnsonMsg.Port;

/**
 * <p>Session Request<br>
 * a: see {@link AnSession} </p>
 * session's DB access is controlled by server
 * 
 * @author odys-z@github.com
 */
public class AnSessionReq extends AnsonBody {
	public static class A {
		public static final String login = "login";
		public static final String logout = "logout";
		public static final String pswd = "pswd";
		public static final String init = "init";
		public static final String touch = "touch";
		public static final String ping = "ping";

		/**
		 * Log in from a synode to a peer synode, with {@link AnSessionReq#synodeId}, not a device id.
		 * @since 1.6.2
		 */
		public static final String synLogin = "syn_login";

		/**
		 * Log in and register (or restore) the client device in one request.
		 * Device clients (Android, desktop) use this act; web clients use {@link #login}.
		 * The reply's profile is the login handler's subclass of {@link JProfile},
		 * e.g. io.oz.jserv.docs.syn.DocProfile, carrying the device id to save
		 * per domain at client side.
		 *
		 * <p>Behaviour of {@link #registLogin} and {@link #login}, after the password check,
		 * where "found" means the id exists in the org's doc_devices, whoever owns it, and
		 * the id's prefix is the synode that issued it (synode0):</p>
		 * <table border="1">
		 * <tr><th>a</th><th>deviceId</th><th>server</th></tr>
		 * <tr><td>regist_login</td><td>none</td>
		 *     <td>register a new device, with or without {@link AnSessionReq#devname};
		 *         reply the new id</td></tr>
		 * <tr><td>regist_login</td><td>found</td>
		 *     <td>use it; update the device name if it differs</td></tr>
		 * <tr><td>regist_login</td><td>not found, prefix is this synode</td>
		 *     <td>register a new device (this synode issued the id, so the row is gone)</td></tr>
		 * <tr><td>regist_login</td><td>not found, prefix is another synode of the domain</td>
		 *     <td>reject: DocsException.DeviceNotSynced, with synode0; the client may log in to synode0,
		 *         or wait for synchronization</td></tr>
		 * <tr><td>regist_login</td><td>not found, unknown or no prefix (old id)</td>
		 *     <td>reject: DocsException.DeviceUnknown; the client tells the user to wait for
		 *         synchronization, and registers again only on the user's choice</td></tr>
		 * <tr><td>login</td><td>none</td>
		 *     <td>as before (web clients); no device in the session</td></tr>
		 * <tr><td>login</td><td>found</td>
		 *     <td>as before, with the id verified</td></tr>
		 * <tr><td>login</td><td>not found</td>
		 *     <td>reject: please upgrade the client. This includes synodes before 1.6.2
		 *         (jserv-album 0.8.4), which log in to peers with login; synodes of a domain
		 *         must be upgraded together</td></tr>
		 * <tr><td>syn_login</td><td>none, synodeId instead</td>
		 *     <td>accepted, no device checks; see {@link #synLogin}</td></tr>
		 * </table>
		 * <p>Rejections of regist_login are thrown as DocsException with a code,
		 * DeviceNotSynced, DeviceUnknown, DevnameUsed (or UpgradeClient), replied as
		 * MsgCode.ext by {@link AnSession}, with the exception in AnsonResp.ex (since 1.6.4,
		 * ServPort#errx()). Rejections of login, to old clients, are SemanticExceptions,
		 * replied as MsgCode.exSession, also in AnsonResp.ex.</p>
		 *
		 * @since 1.6.2
		 */
		public static final String registLogin = "regist_login";
	}
	
	@AnsonCtor(base= {""} )
	public AnSessionReq() {
		super(null, null);
	}

	/**
	 * Session connection is ignored and controlled by server.
	 * 
	 * @param parent
	 */
	public AnSessionReq(AnsonMsg<AnSessionReq> parent) {
		super(parent, null); // session's DB access is controlled by server
	}

	String uid;
	public String uid() { return uid; }
	String token;
	public String token() { return token; }
	String iv;
	public String iv() { return iv; }

	/**
	 * @deprecated No equivalent of AST & C++.
	 */
	HashMap<String, Object> mds;
	public String md(String k) { return mds == null ? null : (String) mds.get(k); }
	public AnSessionReq md(String k, String md) {
		if (k == null || LangExt.isblank(md))
			return this;
		if (mds == null)
			mds = new HashMap<String, Object>();
		mds.put(k, md);
		return this;
	}

	String deviceId;
	public String deviceId() { return deviceId; }

	/** * @since 1.6.2 */
	String synodeId;
	public String synodeId() { return synodeId; }

	/**
	 * The device name for {@link A#registLogin}, can be blank:
	 * clients then show the device id instead.
	 * @since 1.6.2
	 */
	String devname;
	public String devname() { return devname; }

	/**
	 * Format login request message.
	 * 
	 * @param uid
	 * @param tk64
	 * @param iv64
	 * @param deviceId
	 * @return login request message
	 */
	public static AnsonMsg<AnSessionReq> formatLogin(String uid, String tk64, String iv64, String ... deviceId) {
		return formatLoginAct(A.login, uid, tk64, iv64,
				deviceId != null && deviceId.length > 0 ? deviceId[0] : null, null);
	}

	/** * @since 1.6.2 */
	public static AnsonMsg<AnSessionReq> formatSynLogin(String uid, String tk64, String iv64, String synodeId) {
		AnsonMsg<AnSessionReq> jmsg = formatLoginAct(A.synLogin, uid, tk64, iv64, null, null);
		jmsg.body(0).synodeId = synodeId;
		return jmsg;
	}

	public static AnsonMsg<AnSessionReq> formatLoginAct(String a, String uid, String tk64, String iv64,
			String deviceId, String devname) {
		AnsonMsg<AnSessionReq> jmsg = new AnsonMsg<AnSessionReq>(Port.session);

		AnSessionReq itm = new AnSessionReq(jmsg);
		itm.uid = uid;
		itm.a(a);

		itm.setup(uid, tk64, iv64);
		itm.deviceId = deviceId;
		itm.devname  = devname;

		jmsg.body((AnsonBody)itm);
		return jmsg;
	}

	public static AnsonMsg<AnSessionReq> formatLogin2(String uid, String pswdPlain,
			String ... deviceId) throws GeneralSecurityException, IOException {

		AnsonMsg<AnSessionReq> jmsg = new AnsonMsg<AnSessionReq>(Port.session);

		AnSessionReq itm = new AnSessionReq(jmsg);
		itm.uid = uid;
		itm.a("login");

		byte[] iv =   AESHelper2.getRandom();
		String iv64 = AESHelper2.encode64(iv);
		String tk64 = AESHelper2.encrypt(uid, pswdPlain, iv);
		itm.setup(uid, tk64, iv64);

		if (deviceId != null && deviceId.length > 0)
			itm.deviceId = deviceId[0];

		jmsg.body((AnsonBody)itm);
		
		return jmsg;
	}

	private void setup(String uid, String tk64, String iv64) {
		this.uid = uid;
		this.token = tk64;
		this.iv = iv64;
	}
}

