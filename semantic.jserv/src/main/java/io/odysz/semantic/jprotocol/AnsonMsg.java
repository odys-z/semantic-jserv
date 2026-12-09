package io.odysz.semantic.jprotocol;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import io.odysz.anson.Anson;
import io.odysz.anson.AnsonException;
import io.odysz.anson.IJsonable;
import io.odysz.anson.JSONAnsonListener;
import io.odysz.anson.JsonOpt;
import io.odysz.semantics.SessionInf;
import io.odysz.semantics.x.SemanticException;

/** Experiment: for generating the cpp end. */
enum MsgCode2 {ok, exSession, exSemantic, exIo, exTransct, exDA, exGeneral, ext };

/**
 * <p>Base class of message used by {@link io.odysz.semantic.jserv.ServPort }.</p>
 * 1. A incoming json message is parsed by *.serv into JMessage,
 * which can be used to directly to build statements;<br>
 * 2. An outgoing data object which is presented as AnsonMsg&lt;AnsonResp&gt;,
 * which should been directly write into output stream.
 * 
 * @author odys-z@github.com
 */
public class AnsonMsg <T extends AnsonBody> extends Anson {
	/**Port is the conceptual equivalent to the SOAP port, the service methods' group.<br>
	 * Client must use enum name, e.g. heartbeat, session in json.
	 * And url are explained at server side.
	 * 
	 * NOTE:
	 * java code shouldn't use switch-case block on enum. That cause problem
	 * with generated class.
	 * 
	 * @author odys-z@github.com
	 */
	public static enum Port implements IPort {  
		/**
		 * @since 1.5.17 extension for WSPort compitbablity,
		 * should only be used over websocket currently (2026-07-16).
		 */ 
		ping("ping.ws"),

		heartbeat("ping.serv"), session("login.serv"),
		query("r.serv"), update("u.serv"),
		insert("c.serv"),
		/** @deprecated delete is a keyword in cpp, and is replaced by {@link #del} */
		delete("d.serv"), del("d.serv"),
		echo("echo.less"),

		/** serv port for downloading json/xml file or uploading a file.<br>
		 * see io.odysz.semantic.jserv.file.JFileServ in semantic.jserv. */
		file("file.serv"),

		/**
		 * Any user defined request using message body of subclass of JBody must use this port
		 * @deprecated since 1.4.36
		 */ 
		user("user.serv11"),

		/** experimental */
		userstier("users.tier"),
		/** semantic tree of dataset extensions<br>
		 * see io.odysz.semantic.ext.SemanticTree in semantic.jserv. */
		stree("s-tree.serv"),

		/** @deprecated replaced by {@link #stree} */
		stree11("s-tree.serv11"),

		/** dataset extensions<br>
		 * see io.odysz.semantic.ext.Dataset in semantic.jserv. */
		dataset("ds.serv"),

		/** @deprecated replaced by {@link #dataset} */
		dataset11("ds.serv11"),

		/** ds.tier, dataset's semantic tier */
		datasetier("ds.tier"),

		/** document manage's semantic tier */
		docstier("docs.tier"),

		/**
		 * Synode tier service: sync.tier
		 * @since 1.5.0
		 */
		syntier("sync.tier");
		
		static {
			JSONAnsonListener.registFactory(IPort.class, 
				(s) -> {
					try {
						return defaultPortImpl.valof(s);
					} catch (SemanticException e) {
						e.printStackTrace();
						return null;
					}
				});
		}

		private String url;
		@Override public String url() { return url; }
		Port(String url) { this.url = url; }
		@Override
		public IPort valof(String pname) {
			return valueOf(pname);
		}

		@Override
		public IJsonable toBlock(OutputStream stream, JsonOpt... opts) throws AnsonException, IOException {
			stream.write('\"');
			stream.write(name().getBytes());
			stream.write('\"');
			return this;
		}

		@Override
		public IJsonable toJson(StringBuffer buf) throws IOException, AnsonException {
			buf.append('\"');
			buf.append(name().getBytes());
			buf.append('\"');
			return this;
		}	
	};

	/** TODO 2.0: Move ext as 1, ok = 0, and more follow the last one. */
	public enum MsgCode {ok, exSession, exSemantic, exIo, exTransct, exDA, exGeneral, ext, _sentinel_ };

	/**
	 * The default IPort implelemtation.
	 * Used for parsing port name (string) to IPort instance, like {@link #Port}.<br>
	 * */
	static IPort defaultPortImpl;

	/**
	 * <p>Set the default IPort implementation, which is used for parsing port name (string)
	 * to IPort instance, like {@link AnsonMsg.Port}.</p>
	 * <p>Because {{@link Port} only defined limited ports, user must initialize JMessage
	 * with {@link #understandPorts(IPort)}.</p>
	 * <p>An example of how to use this is shown in jserv-sample/io.odysz.jsample.SysMenu.</p>
	 * <p>Also check how to implement IPort extending {@link Port}, see example of
	 * jserv-sample/io.odysz.jsample.protocol.Samport.</p>
	 * 
	 * @param p extended Port
	 * @since 1.5.16, this is recommended not to use directly. Call {@link JProtocol#setup(String, IPort)} instead.
	 * @since 1.5.17, also register the factory. This should relieve the burden of IPort implementation's static registration. 
	 */
	static public void understandPorts(IPort p) {
		// Because of the java enum limitation, or maybe the author's knowledge limitation, 
		// JMessage needing a IPort instance to handle ports that implemented a new version
		// of valof() method for handling all ports.<br>
		// E.g. {@link Samport#menu#valof(name)} can handling both {@link Port} and Samport's enums.
		defaultPortImpl = p;
		
		JSONAnsonListener.registFactory(IPort.class, 
				(s) -> {
					try {
						return defaultPortImpl.valof(s);
					} catch (SemanticException e) {
						e.printStackTrace();
						return null;
					}
				});
	}
	
	public String version = "1.1";

	int seq;
	public int seq() { return seq; }

	IPort port;
	public IPort port() { return port; }

	/**
	 * TODO 2.0: move this to AnsonResp, the equivalent of AnsonBody.a.
	 */
	private MsgCode code;
	public MsgCode code() { return code; }

	public void port(String pport) throws SemanticException {
		/// translate from string to enum
		if (defaultPortImpl == null)
			port = Port.echo.valof(pport);
		else
			port = defaultPortImpl.valof(pport);

		if (port == null)
			throw new SemanticException("Port can not be null. Not initialized? To use JMassage understand ports, call understandPorts(IPort) first.");
	}
	
	/**
	 * There are cases extended ServPort using different IPort class.
	 * This method is used to change port implementation.
	 * FIXME deprecate IPort 
	 * 
	 * @param enport
	 * @return this
	 * @throws SemanticException
	 */
	public AnsonMsg<T> port(IPort enport) throws SemanticException {
		port = enport;
		return this;
	}

	public AnsonMsg() {
		seq = (int) (Math.random() * 1000);
	}

	public AnsonMsg(IPort port) {
		this.port = port;
		seq = (int) (Math.random() * 1000);
	}

	/**Typically for response
	 * @param p 
	 * @param code
	 */
	public AnsonMsg(IPort p, MsgCode code) {
		this.port = p;
		this.code = code;
	}
	
	protected List<T> body;
	public T body(int i) { return body.get(0); }
	public List<T> body() { return body; }

	/**Add a request body to the request list.
	 * @param bodyItem
	 * @return new message object
	 */
	@SuppressWarnings("unchecked")
	public AnsonMsg<T> body(AnsonBody bodyItem) {
		if (body == null)
			body = new ArrayList<T>();
		body.add((T)bodyItem);
		bodyItem.parent = this;
		return this;
	}

	public AnsonMsg<T> incSeq() {
		seq++;
		return this;
	}
	
	AnsonHeader header;
	public AnsonHeader header() { return header; }

	/**
	 * @since 1.5.17 set header by forcing session token.
	 * @param ssInf Session information with repacked token after login.
	 * @return this
	 */
	public AnsonMsg<T> header(SessionInf ssInf) {
		this.header = new AnsonHeader(ssInf.ssid(), ssInf.uid(), ssInf.ssToken);
		return this;
	}
	
	/**
	 * @deprecated 1.5.17, replaced by {@link #header(SessionInf)}
	 * @return this
	 */
	public AnsonMsg<T> header(AnsonHeader header) {
		this.header = header;
		return this;
	}
	
	JsonOpt opts;
	public void opts(JsonOpt readOpts) { this.opts = readOpts; }
	public JsonOpt opts() {
		return opts == null ? new JsonOpt() : opts;
	}

	String addr;
	public AnsonMsg<T> addr(String addr) {
		this.addr = addr;
		return this;
	}

	/**Get remote address if possible
	 * @return address */
	public String addr() { return addr; }

	public AnsonMsg<T> body(List<T> bodyItems) {
		this.body = bodyItems;
		return this;
	}

	public static AnsonMsg<AnsonResp> ok(IPort p, String txt) {
		AnsonResp bd = new AnsonResp(txt);
		return new AnsonMsg<AnsonResp>(p, MsgCode.ok).body(bd);
	}

	public static AnsonMsg<? extends AnsonResp> ok(IPort p, AnsonResp resp) {
		return new AnsonMsg<AnsonResp>(p, MsgCode.ok).body(resp);
	}

	public AnsonMsg<T> uri(String uri) {
		this.body.get(0).uri = uri;
		return this;
	}

	/**
	 * @since 1.5.17
	 * @param synrep
	 */
	@SuppressWarnings("unchecked")
	public void bodys(List<? extends AnsonResp> synrep) {
		if (this.body == null)
			this.body = new ArrayList<T>();
		this.body.addAll((Collection<? extends T>) synrep);
	}

	/**
	 * @since 1.6.4
	 * @param ssInf
	 * @param act
	 * @return this
	 */
	public AnsonMsg<T> header(SessionInf ssInf, String[] act) {
		header(ssInf);
		header.act(act);
		return this;
	}
}
