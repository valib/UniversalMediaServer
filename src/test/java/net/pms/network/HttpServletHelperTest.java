package net.pms.network;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.servlet.AsyncContext;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.pms.PMS;
import net.pms.configuration.UmsConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class HttpServletHelperTest {
	@BeforeAll
	static void configure() throws Exception {
		System.setProperty(PMS.PROPERTY_RUNNING_TESTS, "true");
		PMS.setConfiguration(new UmsConfiguration(false));
	}

	@Test
	void completesSuccessfulCopyAndClosesStreams() {
		copy(false, false);
	}

	@Test
	void toleratesRequestCompletedWhileCopying() {
		copy(true, false);
	}

	@Test
	void disconnectStillClosesInputWhenRequestIsAlreadyComplete() {
		copy(true, true);
	}

	private static void copy(boolean alreadyComplete, boolean disconnect) {
		var completed = new AtomicInteger();
		var inputClosed = new AtomicBoolean();
		var outputClosed = new AtomicBoolean();
		AsyncContext context = (AsyncContext) Proxy.newProxyInstance(
			AsyncContext.class.getClassLoader(), new Class<?>[] {AsyncContext.class}, (proxy, method, args) -> {
				switch (method.getName()) {
					case "start" -> ((Runnable) args[0]).run();
					case "addListener" -> { }
					case "complete" -> {
						completed.incrementAndGet();
						if (alreadyComplete) {
							throw new IllegalStateException("AsyncContext completed and/or Request lifecycle recycled");
						}
					}
					default -> throw new AssertionError(method.getName());
				}
				return null;
			});
		byte[] data = new byte[] {1, 2, 3};
		var in = new ByteArrayInputStream(data) {
			@Override
			public void close() {
				inputClosed.set(true);
			}
		};
		var out = new ByteArrayOutputStream() {
			@Override
			public void flush() throws IOException {
				if (disconnect) {
					throw new IOException("Client disconnected");
				}
			}

			@Override
			public void close() {
				outputClosed.set(true);
			}
		};
		assertDoesNotThrow(() -> HttpServletHelper.copyStreamAsync(in, out, context));
		assertArrayEquals(data, out.toByteArray());
		assertTrue(inputClosed.get());
		assertTrue(outputClosed.get());
		assertEquals(1, completed.get());
	}
}
