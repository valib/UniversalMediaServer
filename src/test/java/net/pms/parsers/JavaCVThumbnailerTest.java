/*
 * This file is part of Universal Media Server, based on PS3 Media Server.
 *
 * This program is a free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; version 2 of the License only.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 *
 * You should have received a copy of the GNU General Public License along with
 * this program; if not, write to the Free Software Foundation, Inc., 51
 * Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package net.pms.parsers;

import java.io.ByteArrayInputStream;
import java.io.File;
import javax.imageio.ImageIO;
import net.pms.PMS;
import net.pms.configuration.UmsConfiguration;
import net.pms.dlna.DLNAThumbnail;
import net.pms.encoders.EngineFactory;
import net.pms.encoders.StandardEngineId;
import net.pms.formats.Format;
import net.pms.formats.FormatFactory;
import net.pms.media.MediaInfo;
import net.pms.store.ThumbnailSource;
import net.pms.util.InputFile;
import org.bytedeco.javacpp.Loader;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class JavaCVThumbnailerTest {
	@BeforeAll
	static void initialize() {
		ParserTest.setUpClass();
	}

	@Test
	void extractsVideoAtTheRequestedTimeWithUnsupportedAudio() throws Exception {
		String platform = Loader.getPlatform();
		assumeTrue(getClass().getResource("/org/bytedeco/ffmpeg/" + platform + "/" + System.mapLibraryName("jniavcodec")) != null);
		File file = ParserTest.getTestFile("video-h264-6ch-ac4.mp4");
		InputFile input = new InputFile();
		input.setFile(file);
		Format format = FormatFactory.getAssociatedFormat(file.getName());
		MediaInfo media = new MediaInfo();
		Parser.parse(media, input, format, Format.VIDEO);
		UmsConfiguration config = PMS.getConfiguration();
		boolean previous = config.isUseJavaCVForVideoThumbs();
		try {
			config.setUseJavaCVForVideoThumbs(true);
			DLNAThumbnail first = Parser.getThumbnail(media, input, format, Format.VIDEO, 4d);
			assertNotNull(first);
			assertEquals(ThumbnailSource.JAVACV_SEEK, media.getThumbnailSource());
			assertEquals(320, first.getWidth());
			assertEquals(180, first.getHeight());
			DLNAThumbnail second = Parser.getThumbnail(media, input, format, Format.VIDEO, 7d);
			assertNotNull(second);
			assertEquals(ThumbnailSource.JAVACV_SEEK, media.getThumbnailSource());
			assertNotEquals(
				ImageIO.read(new ByteArrayInputStream(first.getBytes(false))).getRGB(160, 90),
				ImageIO.read(new ByteArrayInputStream(second.getBytes(false))).getRGB(160, 90)
			);
		} finally {
			config.setUseJavaCVForVideoThumbs(previous);
		}
	}

	@Test
	void keepsFfmpegForDisabledOrUnsupportedInputs() throws Exception {
		assumeTrue(EngineFactory.isEngineAvailable(StandardEngineId.FFMPEG_VIDEO));
		UmsConfiguration config = PMS.getConfiguration();
		boolean previous = config.isUseJavaCVForVideoThumbs();
		try {
			assertFalse(new UmsConfiguration(false).isUseJavaCVForVideoThumbs());
			config.setUseJavaCVForVideoThumbs(false);
			assertUsesFfmpeg("video-h264-aac.mp4");
			config.setUseJavaCVForVideoThumbs(true);
			assertUsesFfmpeg("video-mp4-adpcm.avi");
		} finally {
			config.setUseJavaCVForVideoThumbs(previous);
		}
	}

	private static void assertUsesFfmpeg(String filename) {
		File file = ParserTest.getTestFile(filename);
		InputFile input = new InputFile();
		input.setFile(file);
		Format format = FormatFactory.getAssociatedFormat(file.getName());
		MediaInfo media = new MediaInfo();
		Parser.parse(media, input, format, Format.VIDEO);
		assertNotNull(Parser.getThumbnail(media, input, format, Format.VIDEO, 1d));
		assertEquals(ThumbnailSource.FFMPEG_SEEK, media.getThumbnailSource());
	}
}
