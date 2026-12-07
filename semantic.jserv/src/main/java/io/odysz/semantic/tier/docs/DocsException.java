package io.odysz.semantic.tier.docs;

import static io.odysz.common.LangExt.len;

import io.odysz.semantics.SemanticObject;
import io.odysz.semantics.x.SemanticException;

public class DocsException extends SemanticException {

	private static final long serialVersionUID = 1L;

	public static final int Succeed = 0;
	public static final int IOError = 90;
	public static final int SemanticsError = 91;
	public static final int Duplicate = 99;

	/**
	 * Login rejections, replied with MsgCode.ext by AnSession, see AnSessionReq.A#registLogin.
	 * Reasons: none. The client is too old for the synode: the user must upgrade the app.
	 * @since 1.6.2
	 */
	public static final int UpgradeClient = 80;
	/**
	 * Reasons: [device id, synode0]. The device is registered at synode0, and is not
	 * synchronized to this synode yet. Try later, or log in to synode0.
	 * @since 1.6.2
	 */
	public static final int DeviceNotSynced = 81;
	/**
	 * Reasons: [device id, domain]. The device id is unknown to the domain. The client may
	 * register the device as a new one, on the user's choice.
	 * @since 1.6.2
	 */
	public static final int DeviceUnknown = 82;
	/**
	 * Reasons: [device name, org]. The device name is used by another user of the org.
	 * @since 1.6.2
	 */
	public static final int DevnameUsed = 83;

	/**
	 * ex(new SemanticObject().put("code", code).put("reason", reason));
	 * 
	 * @param code, {@link #Succeed}, ...
	 * @param reasons
	 */
	public DocsException(int code, String... reasons) {
		super("Details in #ex field.");
		ex(new SemanticObject()
			.put("code", code)
			.put("reasons", reasons));
	}

	public int code() {
		return (int) ex().get("code");
	}
	
	public String reason(int i) {
		return ex().get("reasons") == null || i >= len((String[])ex().get("reasons")) ?
				null : ((String[])ex().get("reasons"))[i];
	}
}