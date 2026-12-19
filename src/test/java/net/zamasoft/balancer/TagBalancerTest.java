package net.zamasoft.balancer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.StringReader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * The trees {@link TagBalancer} builds for end tags that close elements left open, compared with Chrome 151's
 * {@code document.body.innerHTML} for the same body (2026-10-09).
 *
 * <p>
 * The HTML Standard ("in body" insertion mode) pops every element above the matching start tag for good; only
 * formatting elements (a, b, i, font ...) come back, through "reconstruct the active formatting elements". Until
 * 2026-10-09 the balancer reopened every popped element, so the text after {@code </div>} went into a copy of an
 * unclosed {@code ul}/{@code li} (and disappeared with a {@code display: none} on the list: the table of contents of
 * wordpress.org).
 * </p>
 *
 * <p>
 * Also table rows whose cells are not closed (one {@code tbody} per row until 2026-10-09: html-entities, textfiles,
 * whatwg-tables) and options inside an {@code optgroup} (they used to close the group: rails-guides), the form end
 * tag and the form element pointer (un.org, lwn.net), tables that close a p outside quirks mode, implied colgroups
 * (w3.org), the options of a datalist, content after the body end tag, form controls and labels inside a button
 * (pmc.ncbi.nlm.nih.gov), and block start tags that leave code, label and other phrasing elements open (react.dev,
 * docusaurus.io).
 * Each case is checked with legacy.xml, with html4.xml, and with legacy.xml switched to html4.xml at the body start
 * tag, as foliojet does for documents in standards mode.
 * </p>
 */
class TagBalancerTest {
	/** Elements innerHTML writes without an end tag. */
	private static final java.util.Set<String> VOID = java.util.Set.of("area", "base", "br", "col", "embed", "hr",
			"img", "input", "link", "meta", "param", "source", "track", "wbr");

	/**
	 * Serializes the body content with the nesting rules of {@code config} (legacy.xml, or html4.xml that foliojet
	 * switches to in standards mode): lower-case names, attributes in source order, text as is. "legacy.xml&gt;html4.xml"
	 * switches at the body start tag, as foliojet's ForeignContentFilter does.
	 */
	private static String body(final String doctype, final String html, final String config) throws Exception {
		return serializeBody(doctype + "<html><head></head><body>" + html + "</body></html>", config, false);
	}

	private static String serializeBody(final String document, final String config, final boolean includeBodyAttributes)
			throws Exception {
		final StringBuilder out = new StringBuilder();
		final boolean[] inBody = { false };
		final SAXParser parser = new SAXParser();
		final TagBalancer balancer = new TagBalancer();
		final String[] configs = config.split(">");
		balancer.setElementProps(ElementProps.getElementProps(configs[0]));
		final org.htmlunit.cyberneko.filters.DefaultFilter switcher = new org.htmlunit.cyberneko.filters.DefaultFilter() {
			@Override
			public void startElement(final org.htmlunit.cyberneko.xerces.xni.QName element,
					final org.htmlunit.cyberneko.xerces.xni.XMLAttributes atts,
					final org.htmlunit.cyberneko.xerces.xni.Augmentations augs) {
				super.startElement(element, atts, augs);
				if (configs.length > 1 && element.getLocalpart().equalsIgnoreCase("body")) {
					balancer.setElementProps(ElementProps.getElementProps(configs[1]));
				}
			}
		};
		parser.setProperty("http://cyberneko.org/html/properties/filters",
				new org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentFilter[] { balancer, switcher });
		parser.setContentHandler(new DefaultHandler() {
			@Override
			public void startElement(final String uri, final String local, final String qName, final Attributes atts) {
				final String name = qName.toLowerCase();
				if (name.equals("body")) {
					inBody[0] = true;
					if (includeBodyAttributes) {
						out.append('[');
						for (int i = 0; i < atts.getLength(); i++) {
							out.append(i == 0 ? "" : " ").append(atts.getQName(i).toLowerCase()).append('=')
									.append(atts.getValue(i));
						}
						out.append("] ");
					}
				} else if (inBody[0]) {
					out.append('<').append(name);
					for (int i = 0; i < atts.getLength(); i++) {
						out.append(' ').append(atts.getQName(i).toLowerCase()).append("=\"").append(atts.getValue(i))
								.append('"');
					}
					out.append('>');
				}
			}

			@Override
			public void endElement(final String uri, final String local, final String qName) {
				final String name = qName.toLowerCase();
				if (name.equals("body")) {
					inBody[0] = false;
				} else if (inBody[0] && !VOID.contains(name)) {
					out.append("</").append(name).append('>');
				}
			}

			@Override
			public void characters(final char[] ch, final int start, final int length) {
				if (inBody[0]) {
					out.append(ch, start, length);
				}
			}
		});
		parser.parse(new InputSource(new StringReader(document)));
		return out.toString();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			# Block end tags do not reopen the blocks and inline elements they close
			<div class="a"><ul class="x"><li>one</div><p>AFTER</p> | <div class="a"><ul class="x"><li>one</li></ul></div><p>AFTER</p>
			<div><ul><li>one<ul><li>two</ul></div><p>after</p> | <div><ul><li>one<ul><li>two</li></ul></li></ul></div><p>after</p>
			<div><ol><li>a<li>b</div>c | <div><ol><li>a</li><li>b</li></ol></div>c
			<p><span class="r">x</p>y | <p><span class="r">x</span></p>y
			<section><div><span>x</section>y | <section><div><span>x</span></div></section>y
			# Formatting elements come back after a block end tag
			<div><b>bold</div>tail | <div><b>bold</b></div><b>tail</b>
			<div><a href="#">x</div>y | <div><a href="#">x</a></div><a href="#">y</a>
			<li><div><i>x</li>y | <li><div><i>x</i></div></li><i>y</i>
			# ... before the next content, not before whitespace or a block (woodgears.ca, 2026-12-08: an unclosed a took in the next card, and the next a closed it)
			<div><a href="1">x</div> <div><a href="2">y</a></div> | <div><a href="1">x</a></div> <div><a href="2">y</a></div>
			<div><b>x</div><p>y</p> | <div><b>x</b></div><p><b>y</b></p>
			<div><b>x</div> <span>y</span> | <div><b>x</b></div> <b><span>y</span></b>
			<div><b>x</div></b>y | <div><b>x</b></div>y
			# ... not after a table or into a cell, and inner ones come back inside outer ones (codex review, 2026-12-08)
			<table><tr><td><p><b>x</p></td></tr></table>y | <table><tbody><tr><td><p><b>x</b></p></td></tr></tbody></table>y
			<table><tr><td><p><b>x</p><td>y</table> | <table><tbody><tr><td><p><b>x</b></p></td><td>y</td></tr></tbody></table>
			<div><code><h2><i>x</h2></div>y | <div><code><h2><i>x</i></h2></code></div><code><i>y</i></code>
			# ... but not an a without href (a link target; ipsj.or.jp's <a name="1"> in the round 22 A/B)
			<div><p>x<a name="1"></p></div><div><p>y</p></div> | <div><p>x<a name="1"></a></p></div><div><p>y</p></div>
			# ... but not after a table cell (a marker in the list of active formatting elements)
			<table><tr><td><b>x</td><td>y</td></tr></table>z | <table><tbody><tr><td><b>x</b></td><td>y</td></tr></tbody></table>z
			# A table written self-closing stays open and holds the rows that follow (mineral data sheets, copper4 round 24, 2026-12-09)
			<table/><tr><td>a<td>b</table>c | <table><tbody><tr><td>a</td><td>b</td></tr></tbody></table>c
			<table><tr><td><table width="95%"/><tr><td>x<td>y</table></td></tr></table> | <table><tbody><tr><td><table width="95%"><tbody><tr><td>x</td><td>y</td></tr></tbody></table></td></tr></tbody></table>
			# An end tag of a cell stops at a table: a stray </td> in a th of a nested table closed the outer cell (copper4 round 28, 2026-12-09, drps.ed.ac.uk)
			<table><tr><td>a<table><tr><th>h</td></th></tr></table>b</td><td>c</td></tr></table> | <table><tbody><tr><td>a<table><tbody><tr><th>h</th></tr></tbody></table>b</td><td>c</td></tr></tbody></table>
			# The start tags of HTML5 block elements close an open p ("close a p element")
			<p>a<section>b</section>c</p> | <p>a</p><section>b</section>c<p></p>
			<p><span>x<nav>y</nav>z | <p><span>x</span></p><nav>y</nav>z
			<div><p>a<figure>f</figure>b</div> | <div><p>a</p><figure>f</figure>b</div>
			<p>a<article>b<header>h</header></article> | <p>a</p><article>b<header>h</header></article>
			<button><p>a<section>b</section></button> | <button><p>a</p><section>b</section></button>
			# A tr in an open cell closes the cell and the row, not the row group ("in cell" mode; one tbody per row until 2026-10-09)
			<table><tr><td>a<tr><td>b</table> | <table><tbody><tr><td>a</td></tr><tr><td>b</td></tr></tbody></table>
			<table><tbody><tr><td>a <span>x</span> <tr><td>b</table> | <table><tbody><tr><td>a <span>x</span> </td></tr><tr><td>b</td></tr></tbody></table>
			<table><thead><tr><th>N<th>C<tbody><tr id=a><td><code>x</code><td><span>A</span> <tr id=b><td>y</table> | <table><thead><tr><th>N</th><th>C</th></tr></thead><tbody><tr id="a"><td><code>x</code></td><td><span>A</span> </td></tr><tr id="b"><td>y</td></tr></tbody></table>
			<table><tr><th>a<td>b<tr><th>c</table> | <table><tbody><tr><th>a</th><td>b</td></tr><tr><th>c</th></tr></tbody></table>
			<table><tr><td><div>a<tr><td>b</table> | <table><tbody><tr><td><div>a</div></td></tr><tr><td>b</td></tr></tbody></table>
			<table><tr><td><b>x<tr><td>y</table>z | <table><tbody><tr><td><b>x</b></td></tr><tr><td>y</td></tr></tbody></table>z
			<table><thead><tr><th>h<tbody><tr><td>a<tr><td>b<tfoot><tr><td>f</table> | <table><thead><tr><th>h</th></tr></thead><tbody><tr><td>a</td></tr><tr><td>b</td></tr></tbody><tfoot><tr><td>f</td></tr></tfoot></table>
			<table><tr><td><table><tr><td>x<tr><td>y</table><tr><td>z</table> | <table><tbody><tr><td><table><tbody><tr><td>x</td></tr><tr><td>y</td></tr></tbody></table></td></tr><tr><td>z</td></tr></tbody></table>
			# Options go inside an optgroup; an optgroup closes an open option and optgroup ("in select" mode)
			<select><option>i</option><optgroup label=g><option>a</option><option>b</option></optgroup><optgroup label=h><option>c</option></optgroup></select> | <select><option>i</option><optgroup label="g"><option>a</option><option>b</option></optgroup><optgroup label="h"><option>c</option></optgroup></select>
			<select><optgroup label=g><option>a<option>b<optgroup label=h><option>c</select> | <select><optgroup label="g"><option>a</option><option>b</option></optgroup><optgroup label="h"><option>c</option></optgroup></select>
			<select><option>a<optgroup label=g><option>b</optgroup><option>c</select> | <select><option>a</option><optgroup label="g"><option>b</option></optgroup><option>c</option></select>
			<select><optgroup label=g><option>a</optgroup><optgroup label=h></select> | <select><optgroup label="g"><option>a</option></optgroup><optgroup label="h"></optgroup></select>
			# </form> takes the form off the stack and leaves the elements open in it open (un.org's search form)
			<section><form><div><div><h2>t</h2><div>x</div></form><div class=a>y</div></section>z | <section><form><div><div><h2>t</h2><div>x</div><div class="a">y</div></div></div></form></section>z
			<div><form><p>a</form>b</div> | <div><form><p>a</p></form>b</div>
			<div><form><span>a</form>b</span>c</div> | <div><form><span>ab</span></form>c</div>
			<form><div>a</form><form><div>b</div></form>c | <form><div>a<form><div>b</div></form>c</div></form>
			# A form start tag is ignored while the form element pointer is set (lwn.net); a form in a table is empty
			<div><form id=c><input> text <p></div><div><form id=l><label>u<input></label></form><form id=s><input></form></div> | <div><form id="c"><input> text <p></p></form></div><div><label>u<input></label><form id="s"><input></form></div>
			<form id=a><table><tr><td></form>x</td></tr></table>y</form>z | <form id="a"><table><tbody><tr><td>x</td></tr></tbody></table>yz</form>
			<table><form><tr><td>a</td></tr></form></table> | <table><form></form><tbody><tr><td>a</td></tr></tbody></table>
			# Outside quirks mode a table closes an open p
			<p>a<table><tr><td>b</table>c | <p>a</p><table><tbody><tr><td>b</td></tr></tbody></table>c
			<p>a<span>s<table><tr><td>b</table>c | <p>a<span>s</span></p><table><tbody><tr><td>b</td></tr></tbody></table>c
			# A col goes into an implied colgroup; a colgroup closes an open one (w3.org)
			<table><col><col><tr><td>a</table> | <table><colgroup><col><col></colgroup><tbody><tr><td>a</td></tr></tbody></table>
			<table><colgroup><col></colgroup><col><tr><td>a</table> | <table><colgroup><col></colgroup><colgroup><col></colgroup><tbody><tr><td>a</td></tr></tbody></table>
			<table><col span=2><thead><tr><th>h</table> | <table><colgroup><col span="2"></colgroup><thead><tr><th>h</th></tr></thead></table>
			<table><colgroup span=1><colgroup span=3><colgroup span=3><thead><tr><th>h</table> | <table><colgroup span="1"></colgroup><colgroup span="3"></colgroup><colgroup span="3"></colgroup><thead><tr><th>h</th></tr></thead></table>
			# The options of a datalist are kept
			<datalist id=x><option value=a><option value=b></datalist>z | <datalist id="x"><option value="a"></option><option value="b"></option></datalist>z
			# A button keeps label, input, select, textarea, closes an open button, and bounds the p a block start tag closes
			<button class=t><label>Back to Top</label><img src=x.svg alt=i></button>z | <button class="t"><label>Back to Top</label><img src="x.svg" alt="i"></button>z
			<button><input type=text value=v></button>z | <button><input type="text" value="v"></button>z
			<button><select><option>a</option></select></button>z | <button><select><option>a</option></select></button>z
			<button><textarea>x</textarea></button>z | <button><textarea>x</textarea></button>z
			<button><label>a<input></label></button>z | <button><label>a<input></label></button>z
			<button>a<button>b</button>c | <button>a</button><button>b</button>c
			<p><button>a<p>b</button>c | <p><button>a<p>b</p></button>c</p>
			# An end tag goes through an open button, except a p's (echostar.com: <button>..</a> took the rest of the page)
			<div><button>a</a></div>b | <div><button>a</button></div>b
			<div><div><button>a</div></div>b | <div><div><button>a</button></div></div>b
			<section><button>a</section>b | <section><button>a</button></section>b
			<ul><li><button>a</ul>b | <ul><li><button>a</button></li></ul>b
			<h2><button>a</h2>b | <h2><button>a</button></h2>b
			<dl><dt><button>a</dl>b | <dl><dt><button>a</button></dt></dl>b
			<li><button>a</li>b | <li><button>a</button></li>b
			# A block start tag leaves code, label, cite, kbd, var ... open; it closes only a p (react.dev's code blocks)
			<code class=x><div>a</div><div>b</div></code>z | <code class="x"><div>a</div><div>b</div></code>z
			<label>u<div>x</div>v</label>w | <label>u<div>x</div>v</label>w
			<cite><p>x</p></cite>y | <cite><p>x</p></cite>y
			<kbd><ul><li>a</ul></kbd>b | <kbd><ul><li>a</li></ul></kbd>b
			<code>a<table><tr><td>b</table>c</code> | <code>a<table><tbody><tr><td>b</td></tr></tbody></table>c</code>
			<code>a<h2>b</h2>c</code>d | <code>a<h2>b</h2>c</code>d
			<var>a<hr>b</var> | <var>a<hr>b</var>
			# </body> closes nothing: what follows, even after </html>, goes on in the body (vercel.com, material-web)
			<div class=x><p>a</p></div></body></html><div><p>b</p></div> | <div class="x"><p>a</p></div><div><p>b</p></div>
			<div><p>a</p></body></html><p>b</p> | <div><p>a</p><p>b</p></div>
			<p>a</body><p>b | <p>a</p><p>b</p>
			<p>a</p></body></html><head><title>t</title></head><body class=y><p>b</p></body></html> | <p>a</p><title>t</title><p>b</p>
			# A line feed right after the start tag of a textarea is dropped (the scanner drops it after a pre)
			<textarea>&#10;x</textarea>y | <textarea>x</textarea>y
			<textarea>&#10;</textarea>y | <textarea></textarea>y
			# A self-closing title inside svg is an element; it took the rest of the document as its text (2026-11-25, Spring's documentation)
			<p>a</p><svg><title/><path d="M0"/></svg><p>b</p> | <p>a</p><svg><title></title><path d="M0"></path></svg><p>b</p>
			<svg><svg></svg><title/><g></g></svg><p>b</p> | <svg><svg></svg><title></title><g></g></svg><p>b</p>
			<div><svg><title>t</title><title/></svg></div>b | <div><svg><title>t</title><title></title></svg></div>b
			# The end tag of an element the balancer does not know closes the open one of its name, not the nearest unknown
			# one: </svg> after an unclosed path closed only the path, and the rest of the document stayed in the svg
			# (2026-11-26, Shopify's theme demo)
			<p>a</p><svg><path d="M0"></svg><div>b</div> | <p>a</p><svg><path d="M0"></path></svg><div>b</div>
			<svg><symbol id=x><path d="M0"></symbol></svg><div>b</div> | <svg><symbol id="x"><path d="M0"></path></symbol></svg><div>b</div>
			<svg><linearGradient id=g><stop offset=0></linearGradient></svg>b | <svg><lineargradient id="g"><stop offset="0"></stop></lineargradient></svg>b
			<x-a><x-b>t</x-a>u | <x-a><x-b>t</x-b></x-a>u
			<x-a>t</x-b>u</x-a>v | <x-a>tu</x-a>v
			""")
	void sameTreeAsChrome(final String html, final String chrome) throws Exception {
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "legacy.xml, html4.xml from body");
	}

	// The balancer keeps the nested links so each div still ends at its own end tag (2026-12-19, propakistani.pk).
	private static final String AUTHOR_BOX = "<div id=\"post-author\"><div class=\"author-box\"><a href=\"/author/x/\">"
			+ "<div class=\"author-img\"></div><div><div class=\"author-name\"><h6>NAME</h6>"
			+ "<a class=\"facebook\" href=\"f\">F</a><a class=\"twitter\" href=\"t\">T</a></div>"
			+ "<div class=\"author-bio\"><p>BIO</p></div></div></a></div>"
			+ "<div class=\"count-wrap\"><div class=\"share-count\"><h3>0</h3><p>Shares</p></div></div>"
			+ "<div class=\"social-share\"><a href=\"s\">S</a></div></div><p>AFTER</p>";

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			AUTHOR_BOX + " | " + AUTHOR_BOX,
			"<a href=x><div><a href=y>Y</a></div>Z</a> | <a href=\"x\"><div><a href=\"y\">Y</a></div>Z</a>",
			"<p><a href=x>1<a href=y>2</a></p> | <p><a href=\"x\">1</a><a href=\"y\">2</a></p>",
			"<a href=x><b>1<a href=y>2</a></b></a> | <a href=\"x\"><b>1</b></a><a href=\"y\">2</a>",
			"<table><tr><td><a href=x><div><a href=y>Y</a></div>Z</a></td></tr></table>"
					+ " | <table><tbody><tr><td><a href=\"x\"><div><a href=\"y\">Y</a></div>Z</a></td></tr></tbody></table>",
			"<ul><li><a href=x><div><a href=y>Y</a></div>Z</a></li></ul>"
					+ " | <ul><li><a href=\"x\"><div><a href=\"y\">Y</a></div>Z</a></li></ul>",
			"<a><section><a><span>1<a>2</a></section>Z</a> | <a><section><a><span>1</span></a><a>2</a></section>Z</a>",
			"<nobr><p><nobr>Y</nobr></p>Z</nobr> | <nobr><p><nobr>Y</nobr></p>Z</nobr>",
			"<nobr>1<nobr>2</nobr> | <nobr>1</nobr><nobr>2</nobr>" })
	void nestedLinksAndNobrKeepInterveningBlocks(final String html, final String expected) throws Exception {
		assertEquals(expected, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
		assertEquals(expected, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
		assertEquals(expected, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "legacy.xml, html4.xml from body");
	}

	/**
	 * Only in quirks mode does a table leave an open p open. The mode comes from the doctype as the HTML Standard
	 * derives it (Chrome 151's document.compatMode: BackCompat for none, HTML 4.01 Transitional without a system
	 * identifier and HTML 3.2). With legacy.xml, the rules foliojet keeps for documents it does not take for
	 * standards mode; html4.xml always closes the p.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			'' | <p>a<table><tbody><tr><td>b</td></tr></tbody></table>c</p>
			<!DOCTYPE html> | <p>a</p><table><tbody><tr><td>b</td></tr></tbody></table>c
			<!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 4.01//EN"> | <p>a</p><table><tbody><tr><td>b</td></tr></tbody></table>c
			<!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 4.01 Transitional//EN"> | <p>a<table><tbody><tr><td>b</td></tr></tbody></table>c</p>
			<!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 4.01 Transitional//EN" "http://www.w3.org/TR/html4/loose.dtd"> | <p>a</p><table><tbody><tr><td>b</td></tr></tbody></table>c
			<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Transitional//EN" "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd"> | <p>a</p><table><tbody><tr><td>b</td></tr></tbody></table>c
			<!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 3.2 Final//EN"> | <p>a<table><tbody><tr><td>b</td></tr></tbody></table>c</p>
			""")
	void tableClosesParagraphOutsideQuirksMode(final String doctype, final String chrome) throws Exception {
		assertEquals(chrome, body(doctype, "<p>a<table><tr><td>b</table>c", "legacy.xml"));
	}

	/**
	 * A noscript in the head, as pages load a style sheet late with a copy for no script (2026-11-30, real-site test
	 * §22: MathWorld). It opened the body, and the body start tag after the head was dropped with its attributes: the
	 * rules on the body's id and classes matched nothing. It stays in the head now, with the head elements and the empty
	 * elements it holds; another element ends it and opens the body, so a noscript left open does not take the page. A
	 * noscript in the body is an element of the body as before.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<head><noscript><link rel=stylesheet href=a.css></noscript></head><body id=topics class=k><p>x</p></body> | [id=topics class=k] <p>x</p>
			<head><title>t</title><noscript><img src=p.gif></noscript></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			<head><noscript><iframe src=g.html height=0></iframe></noscript><style>p{}</style></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			<head><noscript><iframe>FALLBACK <b>b</b></iframe></noscript></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			<head><title>t</title></head><body id=a><noscript><p>n</p></noscript><p>x</p></body> | [id=a] <noscript><p>n</p></noscript><p>x</p>
			<head><noscript><link rel=stylesheet href=a.css></head><div>d</div> | [] <div>d</div>
			""")
	void noscriptInHeadKeepsTheBodyTag(final String document, final String expected) throws Exception {
		this.assertBody(document, expected);
	}

	/** A tracking pixel inside a p in a head noscript cost the body its class (2026-12-19, mdw.ac.at). */
	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"<head><p>one</p></head><body id=a class=boxed><p>two</p> | [id=a class=boxed] <p>one</p><p>two</p>",
			"<head><div id=d><img src=x></div></head><body class=k>y | [class=k] <div id=\"d\"><img src=\"x\"></div>y",
			"<head><img src=x> <img src=y></head><body class=k>z | [class=k] <img src=\"x\"> <img src=\"y\">z",
			"<head><noscript><p><img src=x.png alt=\"\"></p></noscript> <style>.boxed .t{color:red}</style>"
					+ "<link href=a.css></head><body class=boxed><p class=t>TEXT</p>"
					+ " | [class=boxed] <p><img src=\"x.png\" alt=\"\"></p> <style>.boxed .t{color:red}</style>"
					+ "<link href=\"a.css\"><p class=\"t\">TEXT</p>",
			"<head><style>.boxed .t{color:red}</style></head><body class=boxed><p class=t>TEXT</p>"
					+ " | [class=boxed] <p class=\"t\">TEXT</p>",
			"<head><p></p><script src=\"x\"/><img></head><body class=k>y | [class=k] <p></p><script src=\"x\"></script><img>y",
			"<head><div><b>a</b></head><body class=k>b</div><body class=other>c | [class=k] <div><b>a</b>b</div>c",
			"<head><p><img src=x></p></head> | [] <p><img src=\"x\"></p>" })
	void implicitBodyGetsTheBodyTagAttributes(final String document, final String expected) throws Exception {
		this.assertBody(document, expected);
		assertEquals(expected,
				serializeBody("<!DOCTYPE html><html>" + document + "</html>", "legacy.xml>html4.xml", true));
	}

	@Test
	void longTextWithoutABodyTagStreams() throws Exception {
		final String text = new String(new char[32768]).replace('\0', 'x');
		final String document = "<head></head><div><p>first</p><p>" + text + "</p></div>";
		final String expected = "[] <div><p>first</p><p>" + text + "</p></div>";
		this.assertBody(document, expected);
		// By now the body has already been emitted, even without an end-of-document event.
		this.assertBody(document + "<body class=late>tail", expected + "tail");
	}

	@Test
	void styleTextDoesNotCountAsBodyText() throws Exception {
		final String prefix = "<img><style>" + new String(new char[1024]).replace('\0', 'x') + "</style>";
		this.assertBody("<head>" + prefix + "</head><body class=k>y", "[class=k] " + prefix + "y");
	}

	@Test
	void emptyElementsAloneAlsoBoundTheWaitForBody() throws Exception {
		final StringBuilder images = new StringBuilder();
		for (int i = 0; i < 1024; ++i) {
			images.append("<img>");
		}
		this.assertBody("<head>" + images + "</head><body class=late>tail", "[] " + images + "tail");
	}

	/**
	 * A template in the head keeps whatever it holds, and the style sheets after it stay in the head (2026-11-30,
	 * real-site test §26: Starlight's icon template, Astro's documentation came out unstyled). A template in the body
	 * is an element of the body.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<head><template id=t><svg><path d=M0/></svg></template><link rel=stylesheet href=a.css></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			<head><template><div>t</div><p>u</p></template><title>x</title></head><body id=a><p>x</p></body> | [id=a] <p>x</p>
			<head><title>t</title></head><body><template><p>t</p></template><p>x</p></body> | [] <template><p>t</p></template><p>x</p>
			""")
	void templateInHeadKeepsTheHead(final String document, final String expected) throws Exception {
		this.assertBody(document, expected);
	}

	/** The body's attributes and the elements and text in it, after the balancer. */
	private void assertBody(final String document, final String expected) throws Exception {
		assertEquals(expected, serializeBody("<!DOCTYPE html><html>" + document + "</html>", "legacy.xml", true));
	}
}
