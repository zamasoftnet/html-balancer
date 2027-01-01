package net.zamasoft.balancer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

class ForeignContentTest {

	static class Trace extends DefaultHandler {
		private final Deque<String> open = new ArrayDeque<>();
		final StringBuilder text = new StringBuilder();
		String objectParent;
		String tailParent;

		@Override
		public void startElement(String uri, String local, String name, Attributes attributes) {
			name = name.toLowerCase(Locale.ROOT);
			if (name.equals("object")) {
				objectParent = open.peek();
			}
			open.push(name);
		}

		@Override
		public void endElement(String uri, String local, String name) {
			open.pop();
		}

		@Override
		public void characters(char[] ch, int off, int len) {
			text.append(ch, off, len);
			if (new String(ch, off, len).contains("Z")) {
				tailParent = open.peek();
			}
		}
	}

	static Trace parse(SAXParser parser, String fragment) throws Exception {
		var trace = new Trace();
		parser.setContentHandler(trace);
		parser.parse(new InputSource(new StringReader(fragment)));
		return trace;
	}

	/** A greater-than sign ended a foreign CDATA section too early (2026-12-28). */
	@Test
	void foreignCdata() throws Exception {
		for (String root : new String[] { "svg", "math" }) {
			var parser = new SAXParser();
			parser.setFeature("http://cyberneko.org/html/features/scanner/cdata-sections", true);
			var trace = parse(parser, "<body><" + root + "><![CDATA[a>b<c]]></" + root + ">");
			assertEquals("a>b<c", trace.text.toString(), "Lost literal CDATA in " + root);
		}
	}

	/** HTML after nested SVG stayed inside the outer drawing (2026-12-28). */
	@Test
	void innerSvg() throws Exception {
		var trace = parse(new SAXParser(), "<body><svg><svg><p>x</p>Z");
		assertEquals("body", trace.tailParent, "Breakout should leave both SVG roots");
	}

	/** A prefixed name is no HTML element: the metadata in a logo ended its picture and came out as text (2026-12-29). */
	@Test
	void prefixedNames() throws Exception {
		for (String name : new String[] { "li", "p", "font", "table" }) {
			var trace = parse(new SAXParser(), "<body><svg><metadata><rdf:" + name + " size='1'>Z</rdf:" + name
					+ "></metadata></svg>");
			assertEquals("rdf:" + name, trace.tailParent, "The metadata should stay in the picture");
		}
		var trace = parse(new SAXParser(), "<body><svg><metadata><rdf:li>x</rdf:li></metadata></svg>Z");
		assertEquals("body", trace.tailParent, "The text after the picture is outside of it");
		trace = parse(new SAXParser(), "<body><svg><metadata><li>Z");
		assertEquals("li", trace.tailParent, "A plain list item");
	}

	/** Formatting interrupted by a table was lost after its last row (2026-12-28). */
	@Test
	void tableBoundary() throws Exception {
		var trace = parse(new SAXParser(), "<!doctype html><body><p><b>x<table><tr><td>y</table>Z");
		assertEquals("b", trace.tailParent, "Text following the table lost bold formatting");
	}

	/** Bold fallback content leaked beyond the object (2026-12-28). */
	@Test
	void objectBoundary() throws Exception {
		for (String start : new String[] { "<head>", "<body>" }) {
			var trace = parse(new SAXParser(), start + "<object><b>x</object>Z");
			assertEquals("body", trace.objectParent, "Object must leave the head");
			assertEquals("body", trace.tailParent, "Object formatting escaped its fallback");
		}
	}
}
