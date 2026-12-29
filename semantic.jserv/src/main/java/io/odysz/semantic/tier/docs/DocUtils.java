package io.odysz.semantic.tier.docs;

import static io.odysz.common.LangExt.ifnull;
import static io.odysz.common.LangExt.isNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.Date;

import io.odysz.common.DateFormat;
import io.odysz.common.LangExt;
import io.odysz.module.rs.AnResultset;
import io.odysz.semantic.DASemantics.ShExtFilev2;
import io.odysz.semantic.DATranscxt;
import io.odysz.semantic.meta.ExpDocTableMeta;
import io.odysz.semantics.ISemantext;
import io.odysz.semantics.IUser;
import io.odysz.semantics.SemanticObject;
import io.odysz.semantics.x.SemanticException;
import io.odysz.transact.sql.Insert;
import io.odysz.transact.sql.Update;
import io.odysz.transact.x.TransException;

public class DocUtils {
	/**
	 * <p>Create a doc record with a local file, e.g. h_photos - call this after duplication is checked.</p>
	 * <p>This method will insert record, and can trigger ExtFilev2 handling.</p>
	 * <p>Doc is created as in the folder of user/[photo.folder]/;<br>
	 * Doc's device and family are replaced with session information.</p>
	 * 
	 * @deprecated replaced by {@link #createFileBy64(DATranscxt, String, ExpSyncDoc, IUser, ExpDocTableMeta, Update...)}
	 * @param st
	 * @param conn
	 * @param photo
	 * @param usr
	 * @param meta
	 * @param onFileCreateSql
	 * @return doc id
	 * @throws TransException
	 * @throws SQLException
	 * @throws IOException
	public static String createFileB64(DATranscxt st, String conn, ExpSyncDoc photo,
			IUser usr, ExpDocTableMeta meta, Update onFileCreateSql)
			throws TransException, SQLException, IOException {
		if (LangExt.isblank(photo.fullpath()))
			throw new SemanticException("The client path can't be null/empty.");
		
		if (LangExt.isblank(photo.folder(), " - - "))
			throw new SemanticException("Folder of managed docs cannot be empty - which is required for creating media files.");

		Insert ins = st
			.insert(meta.tbl, usr)
			.nv(meta.org, photo.org)
			.nv(meta.uri, photo.uri64)
			.nv(meta.resname, photo.pname)
			.nv(meta.device, usr.deviceId())
			.nv(meta.fullpath, photo.fullpath())
			.nv(meta.createDate, photo.createDate)
			.nv(meta.folder, photo.folder())
			.nv(meta.shareflag, photo.shareflag)
			.nv(meta.shareby, photo.shareby)
			.nv(meta.shareDate, photo.sharedate)
			.nv(meta.size, photo.size)
			;
		
		if (!LangExt.isblank(photo.mime))
			ins.nv(meta.mime, photo.mime);
		
		// add a synchronizing task
		// - also triggered as private storage jserv, but no statement will be added
		if (onFileCreateSql != null)
			ins.post(onFileCreateSql);

		ISemantext insCtx = st.instancontxt(conn, usr);
		SemanticObject res = (SemanticObject) ins.ins(insCtx);
		String pid = res.resulve(meta.tbl, meta.pk, -1);
		return pid;
	}
	 */
	
	/**
	 * Create doc record in table meta.tbl, and trigger syn-change semantics,
	 * if configured semantics.xml/t/s [id = syn-change, t = meta.tbl]
	 * 
	 * @param st
	 * @param conn
	 * @param doc
	 * @param usr
	 * @param meta
	 * @param onFileCreateSql
	 * @return doc-id
	 * @throws TransException
	 * @throws SQLException
	 */
	public static String createFileBy64(DATranscxt st, String conn,
			ExpSyncDoc doc, IUser usr, ExpDocTableMeta meta, Update... onFileCreateSql) throws TransException, SQLException {
		if (LangExt.isblank(doc.fullpath()))
			throw new SemanticException("The client path can't be null/empty.");
		
		if (LangExt.isblank(doc.folder(), " - - "))
			throw new SemanticException("Folder of managed docs cannot be empty - which is required for creating media files.");

		Insert ins = st
			.insert(meta.tbl, usr)
			.nv(meta.org, ifnull(doc.org, usr.orgId()))
			.nv(meta.uri, ifnull(doc.uri64, ""))
			.nv(meta.resname, doc.pname)
			.nv(meta.device, doc.device)
			.nv(meta.fullpath, doc.fullpath())
			.nv(meta.createDate, ifnull(doc.createDate, DateFormat.formatime_utc(new Date())))
			.nv(meta.folder, doc.folder())
			.nv(meta.shareflag, ifnull(doc.shareflag(), ShareFlag.prv.name()))
			.nv(meta.shareby, ifnull(doc.shareby, usr.uid()))
			.nv(meta.shareDate, ifnull(doc.sharedate, DateFormat.format(new Date())))
			.nv(meta.size, doc.size)
			;
		
		if (!LangExt.isblank(doc.mime))
			ins.nv(meta.mime, doc.mime);
		
		// add a synchronizing task
		// - also triggered as private storage jserv, but no statement will be added
		if (!isNull(onFileCreateSql))
			ins.post(onFileCreateSql[0]);

		ISemantext insCtx = st.instancontxt(conn, usr);
		SemanticObject res = (SemanticObject) ins.ins(insCtx);
		return res.resulve(meta.tbl, meta.pk, -1);
	}
	
	/**
	 * Create a doc record with a local file, which is then moved to the record's path, e.g. an uploaded
	 * file at the end of its block chain, or a file a tier has made for the user.
	 * 
	 * <p>With a syn-builder, e.g. io.oz.syn.DBSynTransBuilder, the syn-change semantics is triggered as
	 * a client's push, and the record is synchronized: the file is a synchronizable doc.</p>
	 * 
	 * @param b a syn-builder, for the record to be synchronized
	 * @param conn
	 * @param doc the record, with fullpath (client path), folder, device etc., see
	 * {@link #createFileBy64(DATranscxt, String, ExpSyncDoc, IUser, ExpDocTableMeta, Update...)}
	 * @param file the file, moved to the record's path, i. e. no longer here
	 * @param usr
	 * @param meta e.g. h_photos'
	 * @return doc id
	 * @throws IOException the file can't be moved
	 * @since 1.6.5
	 */
	public static String createSynfile(DATranscxt b, String conn, ExpSyncDoc doc, String file,
			IUser usr, ExpDocTableMeta meta) throws TransException, SQLException, IOException {
		String pid = createFileBy64(b, conn, doc, usr, meta);

		// The target folder always exists, since the semantics handler, by calling ExtFileInsertv2.sql(), has touched it.
		String target = resolvExtpath_byeid(b, conn, pid, usr, meta);
		Files.move(Paths.get(file), Paths.get(target), StandardCopyOption.REPLACE_EXISTING);
		return pid;
	}

	/**
	 * Delete a doc record, created by
	 * {@link #createSynfile(DATranscxt, String, ExpSyncDoc, String, IUser, ExpDocTableMeta)},
	 * by its synuid, which is the same on every synode, wherever, and from whichever device, it was created.
	 * 
	 * <p>With a syn-builder, the syn-change semantics is triggered, and the record is deleted on all synodes.</p>
	 * 
	 * @param b a syn-builder, for the deletion to be synchronized
	 * @param synuid the record's {@link ExpDocTableMeta#io_oz_synuid}
	 * @return the deletion's result
	 * @since 1.6.5
	 */
	public static SemanticObject delSynfile(DATranscxt b, String conn, String synuid,
			IUser usr, ExpDocTableMeta meta) throws TransException, SQLException {
		return (SemanticObject) b
				.delete(meta.tbl, usr)
				.whereEq(meta.io_oz_synuid, synuid)
				.d(b.instancontxt(conn, usr));
	}

	/**
	 * Resolved root path for file saving.
	 * This method will visit database, and should be called only by the caller of
	 * {@link DocUtils#createFileB64(DATranscxt, String, ExpSyncDoc, IUser, ExpDocTableMeta, Update)},
	 * after the ext-file semantics handler, {@link ShExtFilev2}, generated external
	 * file system uri according to configurations.
	 * 
	 * @param st
	 * @param conn
	 * @param docId
	 * @param usr
	 * @param meta
	 * @return resolved root path 
	 * @throws TransException
	 * @throws SQLException
	 * @since 1.5.16 replaced by {@link #resolvExtpath_byeid(DATranscxt, String, String, IUser, ExpDocTableMeta)}
	 * which will not re-compose the ext-path with resname and pk, only depends on uri64.
	 */
	public static String resolvExtroot(DATranscxt st, String conn, String docId,
			IUser usr, ExpDocTableMeta meta) throws TransException, SQLException {
		ISemantext stx = st.instancontxt(conn, usr);
		AnResultset rs = (AnResultset) st
				.select(meta.tbl)
				.col(meta.uri).col(meta.folder).col(meta.resname)
				.whereEq(meta.pk, docId)
				.rs(stx)
				.rs(0);
	
		if (!rs.next())
			throw new SemanticException("Can't find file for id: %s (permission of %s)", docId, usr.uid());
	
		return ShExtFilev2.resolvUri(conn, docId, rs.getString(meta.uri), rs.getString(meta.resname), meta);
	}

	/**
	 * @param st
	 * @param conn
	 * @param docId
	 * @param usr
	 * @param meta
	 * @return physical ext-file path
	 * @throws TransException
	 * @throws SQLException
	 */
	public static String resolvExtpath_byeid(DATranscxt st, String conn, String docId,
			IUser usr, ExpDocTableMeta meta) throws TransException, SQLException {
		ISemantext stx = st.instancontxt(conn, usr);
		AnResultset rs = (AnResultset) st
				.select(meta.tbl)
				.col(meta.uri).col(meta.folder).col(meta.resname)
				.whereEq(meta.pk, docId)
				.rs(stx)
				.rs(0);
	
		if (!rs.next())
			throw new SemanticException("Can't find file for id: %s (permission of %s)", docId, usr.uid());
	
		return ShExtFilev2.resolvUri(rs.getString(meta.uri));
	}

	public static String resolvExtpath_byuid(DATranscxt st, String conn, String synuid,
			IUser usr, ExpDocTableMeta meta) throws TransException, SQLException {
		ISemantext stx = st.instancontxt(conn, usr);
		AnResultset rs = (AnResultset) st
				.select(meta.tbl)
				.col(meta.uri).col(meta.folder).col(meta.resname)
				.whereEq(meta.io_oz_synuid, synuid)
				.rs(stx)
				.rs(0);
	
		if (!rs.next())
			throw new SemanticException("Can't find file for synuid: %s (permission of %s)", synuid, usr.uid());
	
		return ShExtFilev2.resolvUri(rs.getString(meta.uri));
	}
	
}
