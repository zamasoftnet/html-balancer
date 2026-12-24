package net.zamasoft.balancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * What a document gets does not depend on how the document before it ended on the same parser, nor on a second
 * reading of its start after a meta element changed the encoding (2026-12-24).
 */
class DocumentBoundaryTest {
	private static final String FRAGMENT = "http://cyberneko.org/html/features/balance-tags/document-fragment";

	/** Writes the events as markup; throws at the nth call of characters when {@code failAtText} is not negative. */
	private static final class Log extends DefaultHandler {
		final StringBuilder out = new StringBuilder();
		int failAtText = -1;

		@Override
		public void startElement(final String uri, final String local, final String name, final Attributes atts) {
			this.out.append('<').append(name);
			for (int i = 0; i < atts.getLength(); ++i) {
				this.out.append(' ').append(atts.getQName(i)).append("=\"").append(atts.getValue(i)).append('"');
			}
			this.out.append('>');
		}

		@Override
		public void endElement(final String uri, final String local, final String name) {
			this.out.append("</").append(name).append('>');
		}

		@Override
		public void characters(final char[] ch, final int start, final int length) {
			if (this.failAtText-- == 0) {
				throw new IllegalStateException("the handler stops");
			}
			this.out.append(ch, start, length);
		}

		@Override
		public void endDocument() {
			this.out.append("{end}");
		}
	}

	private static String parse(final SAXParser parser, final InputSource source) throws Exception {
		final Log log = new Log();
		parser.setContentHandler(log);
		parser.parse(source);
		return log.out.toString();
	}

	private static String parse(final SAXParser parser, final String document) throws Exception {
		return parse(parser, new InputSource(new StringReader(document)));
	}

	/** A reader that fails after it gave the document. */
	private static Reader failingAtTheEnd(final String document) {
		return new Reader() {
			private int at;

			@Override
			public int read(final char[] buf, final int off, final int len) throws IOException {
				if (this.at >= document.length()) {
					throw new IOException("the input fails");
				}
				final int n = Math.min(len, document.length() - this.at);
				document.getChars(this.at, this.at + n, buf, off);
				this.at += n;
				return n;
			}

			@Override
			public void close() {
				// nothing to close
			}
		};
	}

	/** The spaces before the root element are kept for the start of the body: the input fails while they are kept. */
	private static SAXParser parserAfterAnInputThatFailedBeforeTheBody() {
		final SAXParser parser = new SAXParser();
		parser.setContentHandler(new Log());
		assertThrows(IOException.class, () -> parser
				.parse(new InputSource(failingAtTheEnd("<!DOCTYPE html> \n <html><head><title>One</title>"))));
		return parser;
	}

	@Test
	void theNextDocumentDoesNotGetWhatAFailedDocumentLeft() throws Exception {
		final String two = "<html><head><title>Two</title></head><body><p>second</p></body></html>";
		assertEquals(parse(new SAXParser(), two), parse(parserAfterAnInputThatFailedBeforeTheBody(), two));
	}

	@Test
	void aFragmentAfterAFailedDocumentKeepsItsTextAndEndTags() throws Exception {
		final SAXParser fresh = new SAXParser();
		fresh.setFeature(FRAGMENT, true);
		final SAXParser used = parserAfterAnInputThatFailedBeforeTheBody();
		used.setFeature(FRAGMENT, true);
		assertEquals("<p>fragment text</p>{end}", parse(fresh, "<p>fragment text</p>"));
		assertEquals("<p>fragment text</p>{end}", parse(used, "<p>fragment text</p>"));
	}

	@Test
	void theNextDocumentIsReplayedAfterAHandlerThatThrewInAReplay() throws Exception {
		final String document = "<!DOCTYPE html> \n <html><head><title>T</title></head><body><p>text</p></body></html>";
		final SAXParser parser = new SAXParser();
		final Log failing = new Log();
		// call 0 is the title; call 1 is the spaces before the root element, which are replayed after the start of
		// the body
		failing.failAtText = 1;
		parser.setContentHandler(failing);
		assertThrows(IllegalStateException.class, () -> parser.parse(new InputSource(new StringReader(document))));
		assertEquals("<html><head><title>T</title></head><body>", failing.out.toString());

		assertEquals(parse(new SAXParser(), document), parse(parser, document));
	}

	/** The document as bytes in UTF-8, read as Windows-1252 until its meta element says otherwise. */
	private static String parseBytes(final String document) throws Exception {
		final SAXParser parser = new SAXParser();
		parser.setFeature("http://cyberneko.org/html/features/scanner/ignore-specified-charset", false);
		parser.setProperty("http://cyberneko.org/html/properties/default-encoding", "Windows-1252");
		return parse(parser, new InputSource(new ByteArrayInputStream(document.getBytes(StandardCharsets.UTF_8))));
	}

	@Test
	void aSelfClosingScriptBeforeTheMetaThatChangesTheEncodingHasNoContent() throws Exception {
		// The link is between them: at its start tag the balancer tells the scanner that the next script has content
		final String document = "<html><head><script src=\"a.js\"/><link rel=\"stylesheet\" href=\"s.css\">"
				+ "<meta charset=\"UTF-8\"><title>t</title></head><body class=\"c\"><p>caf\u00e9</p></body></html>";
		final String events = parseBytes(document);
		assertEquals(parse(new SAXParser(), document), events);
		assertEquals("<html><head><script src=\"a.js\"></script><link rel=\"stylesheet\" href=\"s.css\"></link>"
				+ "<meta charset=\"UTF-8\"></meta><title>t</title></head><body class=\"c\"><p>caf\u00e9</p></body></html>{end}",
				events);
	}

	@Test
	void theElementsBetweenThatScriptAndTheNextScriptEndTagAreKept() throws Exception {
		final String document = "<html><head><script src=\"a.js\"/><link rel=\"stylesheet\" href=\"s.css\">"
				+ "<meta charset=\"UTF-8\"><title>t</title><style>p { color: red }</style><script>a<b</script></head>"
				+ "<body class=\"c\"><p>caf\u00e9</p></body></html>";
		assertEquals(parse(new SAXParser(), document), parseBytes(document));
	}

	@Test
	void aScriptWithAnEndTagBeforeThatMetaIsStillReadAsText() throws Exception {
		final String document = "<html><head><script src=\"a.js\"/><script>a<b>c</script><link rel=\"stylesheet\" href=\"s.css\">"
				+ "<meta charset=\"UTF-8\"><title>t</title></head><body><p>caf\u00e9</p></body></html>";
		final String events = parseBytes(document);
		assertEquals(parse(new SAXParser(), document), events);
		assertEquals("<html><head><script src=\"a.js\"></script><script>a<b>c</script>"
				+ "<link rel=\"stylesheet\" href=\"s.css\"></link><meta charset=\"UTF-8\"></meta><title>t</title></head>"
				+ "<body><p>caf\u00e9</p></body></html>{end}", events);
	}
}
