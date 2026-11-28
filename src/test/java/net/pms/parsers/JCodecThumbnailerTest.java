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

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;
import net.pms.PMS;
import net.pms.configuration.UmsConfiguration;
import net.pms.encoders.EngineFactory;
import net.pms.encoders.StandardEngineId;
import net.pms.formats.Format;
import net.pms.formats.FormatFactory;
import net.pms.media.MediaInfo;
import net.pms.store.ThumbnailSource;
import net.pms.util.InputFile;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.Test;

class JCodecThumbnailerTest {
	@Test
	void seeksToDifferentFramesAndPreservesAspectRatio() throws IOException {
		File file = ParserTest.getTestFile("video-h264-aac.mp4");
		BufferedImage first = thumbnailAt(file, 0);
		BufferedImage later = thumbnailAt(file, 4);
		assertEquals(320, later.getWidth());
		assertEquals(180, later.getHeight());
		assertNotEquals(first.getRGB(160, 90), later.getRGB(160, 90));
	}

	private static BufferedImage thumbnailAt(File file, int seconds) throws IOException {
		byte[] bytes = JCodecThumbnailer.getThumbnail(file, seconds);
		assertNotNull(bytes);
		return ImageIO.read(new ByteArrayInputStream(bytes));
	}

	@Test
	void declinesUnsupportedCodecAndOutOfRangeSeek() throws IOException {
		assertNull(JCodecThumbnailer.getThumbnail(ParserTest.getTestFile("video-av1.mp4"), 0));
		File file = ParserTest.getTestFile("video-h264-aac.mp4");
		assertNull(JCodecThumbnailer.getThumbnail(file, 60));
		assertNull(JCodecThumbnailer.getThumbnail(file, -1));
	}

	@Test
	void usesFfmpegWhenJCodecCannotDecodeTheRequestedPicture() {
		ParserTest.setUpClass();
		assumeTrue(EngineFactory.isEngineAvailable(StandardEngineId.FFMPEG_VIDEO));
		UmsConfiguration config = PMS.getConfiguration();
		boolean previous = config.isUseJCodecForVideoThumbs();
		try {
			config.setUseJCodecForVideoThumbs(true);
			File file = ParserTest.getTestFile("video-h264-6ch-ac4.mp4");
			InputFile input = new InputFile();
			input.setFile(file);
			Format format = FormatFactory.getAssociatedFormat(file.getName());
			MediaInfo media = new MediaInfo();
			Parser.parse(media, input, format, Format.VIDEO);
			assertNotNull(Parser.getThumbnail(media, input, format, Format.VIDEO, 0d));
			assertEquals(ThumbnailSource.JCODEC_SEEK, media.getThumbnailSource());
			// This seek hits a missing reference picture in JCodec 0.2.5.
			assertNotNull(Parser.getThumbnail(media, input, format, Format.VIDEO, 4d));
			assertEquals(ThumbnailSource.FFMPEG_SEEK, media.getThumbnailSource());
		} finally {
			config.setUseJCodecForVideoThumbs(previous);
		}
	}
}
