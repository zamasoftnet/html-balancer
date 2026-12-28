package net.zamasoft.balancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.htmlunit.cyberneko.xerces.xni.QName;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentFilter;
import org.junit.jupiter.api.Test;

class TemplateBoundaryTest {

	private static SAXParser parser() throws Exception {
		var parser = new SAXParser();
		var balancer = new TagBalancer();
		parser.setProperty("http://cyberneko.org/html/properties/filters",
				new XMLDocumentFilter[] { new TemplateFilter(balancer), balancer });
		return parser;
	}

	/** Nested template content reached the document or closed a live element (2026-12-28). */
	@Test
	void inertFragment() throws Exception {
		var result = ForeignContentTest.parse(parser(),
				"<body><b>A<template></b><template>B</template>C</template>Z</b>");
		assertEquals("AZ", result.text.toString(), "Template text must be inert");
		assertEquals("b", result.tailParent, "Template end tag escaped into the document");
	}

	/** An integration point from another namespace admitted HTML (2026-12-28). */
	@Test
	void namespace() throws Exception {
		for (String[] pair : new String[][] { { "svg", "mtext" }, { "math", "desc" } }) {
			var stack = new InfoStack();
			for (String name : pair) {
				stack.push(new Info(null, new QName(null, name, name, null), null));
			}
			assertNotEquals(Info.Content.HTML, stack.peek().content, pair[1] + " switched the wrong namespace");
		}
	}

	/** An unclosed drawing in inert content changed how the following title was scanned (2026-12-28). */
	@Test
	void resumeSvg() throws Exception {
		var trace = ForeignContentTest.parse(parser(),
				"<body><template><svg></template><title>a<b>c</title>Z");
		assertEquals("a<b>cZ", trace.text.toString(), "Scanner did not resume HTML title parsing");
	}
}
