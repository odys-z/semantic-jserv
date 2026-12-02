package io.oz.album.helpers;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The fields a synode stores for a doc, from any exiftool version (CI test, the reference for a
 * later parser):
 *
 * <ol>
 * <li>stable: {@code exiftool -s -n <tags>}, tag names and numeric values;</li>
 * <li>guessed: what is still missing, from the readable output ({@code exiftool <file>}),
 *     with the label / value patterns known across versions.</li>
 * </ol>
 *
 * Geo-locations are signed decimal degrees, x = longitude, y = latitude (h_photos.geox, geoy).
 * Width / height and rotation follow ExiftoolSyntax: the orientation mapped to 0, 90, 180, 270,
 * and width / height swapped for a 90 / 270 rotation if height &lt; width.
 */
class ExifRequired {

	static final String STABLE = "stable", GUESSED = "guessed", FILE = "file", DEFAULT = "default";

	static final List<String> stableTags = List.of(
		"-FileType", "-MIMEType", "-FileSize",
		"-Composite:ImageSize", "-ImageWidth", "-ImageHeight",
		"-Orientation", "-Rotation",
		"-Composite:GPSLatitude", "-Composite:GPSLongitude", "-GPSLatitudeRef", "-GPSLongitudeRef",
		"-GPSCoordinates", "-GPSPosition");

	/** {@code exiftool -s}: "GPSLatitude                     : 30.7241611111111" */
	static final Pattern stableLine   = Pattern.compile("^([A-Za-z0-9]+)\\s*:\\s?(.*)$");
	/** {@code exiftool}: "GPS Latitude                    : 30 deg 43' 26.98\" N" */
	static final Pattern readableLine = Pattern.compile("^(.+?)\\s+:\\s?(.*)$");

	static final Pattern number = Pattern.compile("^\\s*([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)\\s*$");
	static final Pattern numbers2 = Pattern.compile("([-+]?\\d+(?:\\.\\d+)?)[\\s,]+([-+]?\\d+(?:\\.\\d+)?)");
	static final Pattern size2 = Pattern.compile("(\\d+)(?:\\.\\d+)?\\s*[x\u00d7 ]\\s*(\\d+)");
	static final Pattern dms = Pattern.compile(
		"([-+]?\\d+(?:\\.\\d+)?)\\s*deg(?:\\s*(\\d+(?:\\.\\d+)?)')?(?:\\s*(\\d+(?:\\.\\d+)?)\")?\\s*([NSEW])?");

	/** Orientation's readable values, EXIF 1 - 8 */
	static final List<String> orientations = List.of("Horizontal (normal)", "Mirror horizontal", "Rotate 180",
		"Mirror vertical", "Mirror horizontal and rotate 270 CW", "Rotate 90 CW",
		"Mirror horizontal and rotate 90 CW", "Rotate 270 CW");

	String fileType;
	String mime;
	long size;
	Long exifSize;
	Integer width, height;
	Integer rotation;
	Double lon, lat;

	/** field: stable / guessed / file / default */
	final Map<String, String> source = new LinkedHashMap<String, String>();

	String stableOut, readableOut;

	/**
	 * @param exiftool the command, e.g. [exiftool] or [C:/.../exiftool.bat]
	 * @param guessOnly true: the readable output only, testing the guessing alone
	 */
	static ExifRequired parse(List<String> exiftool, Path f, boolean guessOnly) throws IOException, InterruptedException {
		ExifRequired r = new ExifRequired();
		r.size = Files.size(f);
		r.source.put("size", FILE);

		if (!guessOnly) {
			List<String> cmd = new ArrayList<String>(exiftool);
			cmd.add("-s"); cmd.add("-n");
			cmd.addAll(stableTags);
			cmd.add(f.toString());
			r.stableOut = run(cmd);
			r.stable(tags(r.stableOut, stableLine));
		}

		List<String> cmd = new ArrayList<String>(exiftool);
		cmd.add(f.toString());
		r.readableOut = run(cmd);
		r.guess(tags(r.readableOut, readableLine));

		r.normalize();
		return r;
	}

	void stable(Map<String, String> t) {
		fileType = set("type", t.get("FileType"), STABLE);
		mime = set("mime", t.get("MIMEType"), STABLE);

		Double fs = num(t.get("FileSize"));
		if (fs != null) exifSize = fs.longValue();

		int[] wh = size2(t.get("ImageSize"));
		if (wh == null) wh = ints(t.get("ImageWidth"), t.get("ImageHeight"));
		if (wh != null) { width = wh[0]; height = wh[1]; source.put("width-height", STABLE); }

		Double o = num(t.get("Orientation"));
		Double rot = num(t.get("Rotation"));
		if (o != null) { rotation = orient2rotation(o.intValue()); source.put("rotation", STABLE); }
		else if (rot != null) { rotation = rot.intValue(); source.put("rotation", STABLE); }

		Double la = num(t.get("GPSLatitude")), lo = num(t.get("GPSLongitude"));
		if (la != null && lo != null) {
			// the Composite values are signed; be sure if a version gives the EXIF ones
			if (la > 0 && "S".equalsIgnoreCase(t.get("GPSLatitudeRef")))  la = -la;
			if (lo > 0 && "W".equalsIgnoreCase(t.get("GPSLongitudeRef"))) lo = -lo;
			geo(lo, la, STABLE);
		}
		else for (String k : new String[] {"GPSCoordinates", "GPSPosition"}) {
			double[] ll = numbers2(t.get(k));
			if (ll != null) { geo(ll[1], ll[0], STABLE); break; }
		}
	}

	/** Fills what is still missing from the readable output. */
	void guess(Map<String, String> t) {
		if (fileType == null) fileType = set("type", t.get("File Type"), GUESSED);
		if (mime == null) mime = set("mime", t.get("MIME Type"), GUESSED);

		if (width == null) {
			int[] wh = size2(t.get("Image Size"));
			if (wh == null) wh = ints(t.get("Image Width"), t.get("Image Height"));
			if (wh != null) { width = wh[0]; height = wh[1]; source.put("width-height", GUESSED); }
		}

		if (rotation == null) {
			String o = t.get("Orientation");
			Integer r = null;
			if (o != null) {
				int i = orientations.indexOf(o.trim());
				if (i >= 0) r = orient2rotation(i + 1);
				else {
					Double n = num(o);
					if (n != null) r = orient2rotation(n.intValue());
				}
			}
			if (r == null) {
				Matcher m = Pattern.compile("(\\d+)").matcher(String.valueOf(t.get("Rotation")));
				if (m.find()) r = Integer.valueOf(m.group(1));
			}
			if (r != null) { rotation = r; source.put("rotation", GUESSED); }
		}

		if (lat == null) {
			Double la = degrees(t.get("GPS Latitude")), lo = degrees(t.get("GPS Longitude"));
			if (la != null && lo != null) geo(lo, la, GUESSED);
			else for (String k : new String[] {"GPS Position", "GPS Coordinates"}) {
				String v = t.get(k);
				if (v == null) continue;
				String[] ll = v.split(",");
				if (ll.length >= 2) {
					la = degrees(ll[0]); lo = degrees(ll[1]);
					if (la != null && lo != null) { geo(lo, la, GUESSED); break; }
				}
			}
		}
	}

	void normalize() {
		if (rotation == null) { rotation = 0; source.put("rotation", DEFAULT); }
		if (width != null && (rotation == 90 || rotation == 270) && height < width) {
			int w = width; width = height; height = w;
		}
	}

	void geo(double x, double y, String src) {
		lon = x; lat = y;
		source.put("geo", src);
	}

	String set(String field, String v, String src) {
		if (v == null || v.isBlank()) return null;
		source.put(field, src);
		return v.trim();
	}

	/** ExiftoolSyntax's mapping */
	static int orient2rotation(int orient) {
		return orient == 1 || orient == 2 ? 0
			: orient == 3 || orient == 4 ? 180
			: orient == 6 || orient == 5 ? 90
			: orient == 8 || orient == 7 ? 270
			: orient;
	}

	/** "30 deg 43' 26.98\" N", "-79 deg 14' 7.44\"", or "30.72416" */
	static Double degrees(String v) {
		if (v == null) return null;
		Matcher m = dms.matcher(v);
		if (m.find()) {
			double d = Math.abs(Double.parseDouble(m.group(1)))
					+ (m.group(2) == null ? 0 : Double.parseDouble(m.group(2)) / 60)
					+ (m.group(3) == null ? 0 : Double.parseDouble(m.group(3)) / 3600);
			boolean neg = m.group(1).startsWith("-") || "S".equals(m.group(4)) || "W".equals(m.group(4));
			return neg ? -d : d;
		}
		return num(v);
	}

	static Double num(String v) {
		if (v == null) return null;
		Matcher m = number.matcher(v);
		return m.matches() ? Double.valueOf(m.group(1)) : null;
	}

	static double[] numbers2(String v) {
		if (v == null) return null;
		Matcher m = numbers2.matcher(v);
		return m.find() ? new double[] {Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))} : null;
	}

	static int[] size2(String v) {
		if (v == null) return null;
		Matcher m = size2.matcher(v);
		return m.find() ? new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))} : null;
	}

	static int[] ints(String w, String h) {
		Double a = num(w), b = num(h);
		return a == null || b == null ? null : new int[] {a.intValue(), b.intValue()};
	}

	/** First value of each tag; lines not matching the pattern are skipped. */
	static Map<String, String> tags(String out, Pattern line) {
		Map<String, String> t = new LinkedHashMap<String, String>();
		for (String l : out.split("\\R")) {
			Matcher m = line.matcher(l);
			if (m.matches()) t.putIfAbsent(m.group(1).trim(), m.group(2).trim());
		}
		return t;
	}

	static String run(List<String> cmd) throws IOException, InterruptedException {
		Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
		p.getOutputStream().close();
		ByteArrayOutputStream buf = new ByteArrayOutputStream();
		try (InputStream in = p.getInputStream()) { in.transferTo(buf); }
		if (!p.waitFor(120, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			throw new IOException("timeout: " + cmd);
		}
		return buf.toString(UTF_8);
	}

	String row() {
		return String.format("%s | %s | %s | %s | %s | %s",
			fileType, mime,
			width == null ? "" : width + "x" + height,
			rotation,
			lat == null ? "" : String.format("%.6f, %.6f", lon, lat),
			source.entrySet().stream()
				.filter(e -> !e.getValue().equals(STABLE) && !e.getValue().equals(FILE))
				.map(e -> e.getKey() + ": " + e.getValue())
				.reduce((a, b) -> a + ", " + b).orElse(""));
	}

	@Override
	public String toString() {
		return String.format("type %s, mime %s, size %s (exif %s), w-h %s, rotation %s, x %s, y %s, sources %s",
			fileType, mime, size, exifSize, Arrays.toString(width == null ? null : new int[] {width, height}),
			rotation, lon, lat, source);
	}
}
