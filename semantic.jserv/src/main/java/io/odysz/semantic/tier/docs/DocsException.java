package io.odysz.semantic.tier.docs;

import static io.odysz.common.LangExt.len;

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
	 * Arguments of the message shown to the user, e.g. [device id, synode0] for
	 * {@link #DeviceNotSynced}.
	 * @since 1.6.2
	 */
	protected String[] reasons;

	/**
	 * For antson's deserializing at clients, e.g. in HttpServClient.post().
	 * @since 1.6.2
	 */
	public DocsException() {
		super();
	}

	/**
	 * Since 1.6.2, the code and reasons are fields of this exception, serialized
	 * with {@link #toBlock(io.odysz.anson.JsonOpt...)}, instead of the ex object.
	 * 
	 * @param code, {@link #Succeed}, ...
	 * @param reasons
	 */
	public DocsException(int code, String... reasons) {
		super("Details in #ex field.");
		this.excode  = code;
		this.reasons = reasons;
	}

	/** @return {@link #excode()} */
	public int code() {
		return excode;
	}

	public String[] reasons() {
		return reasons == null ? new String[0] : reasons;
	}

	public String reason(int i) {
		return i < 0 || i >= len(reasons) ? null : reasons[i];
	}

	/**
	 * Also for a deserialized exception, which has no message.
	 */
	@Override
	public String getMessage() {
		return String.format("DocsException %d: %s", excode, String.join(", ", reasons()));
	}
}
