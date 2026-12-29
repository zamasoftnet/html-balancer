package net.zamasoft.balancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
	 * switches after the balancer has taken the body start tag, as foliojet's StandardsModeFilter does in front of it.
	 */
	private static String body(final String doctype, final String html, final String config) throws Exception {
		return serializeBody(doctype + "<html><head></head><body>" + html + "</body></html>", config, false);
	}

	private static String serializeBody(final String document, final String config, final boolean includeBodyAttributes)
			throws Exception {
		return serializeSection(document, config, "body", includeBodyAttributes);
	}

	private static String serializeSection(final String document, final String config, final String section,
			final boolean includeAttributes) throws Exception {
		final StringBuilder out = new StringBuilder();
		final boolean[] inSection = { false };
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
				new org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentFilter[] { switcher, balancer });
		parser.setContentHandler(new DefaultHandler() {
			@Override
			public void startElement(final String uri, final String local, final String qName, final Attributes atts) {
				final String name = qName.toLowerCase();
				if (name.equals(section)) {
					inSection[0] = true;
					if (includeAttributes) {
						out.append('[');
						for (int i = 0; i < atts.getLength(); i++) {
							out.append(i == 0 ? "" : " ").append(atts.getQName(i).toLowerCase()).append('=')
									.append(atts.getValue(i));
						}
						out.append("] ");
					}
				} else if (inSection[0]) {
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
				if (name.equals(section)) {
					inSection[0] = false;
				} else if (inSection[0] && !VOID.contains(name)) {
					out.append("</").append(name).append('>');
				}
			}

			@Override
			public void characters(final char[] ch, final int start, final int length) {
				if (inSection[0]) {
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
			# Non-void HTML elements written self-closing hold what follows until the usual rules close them (2026-12-20, copper4 round 92, spectrio.com)
			<section class=h />a<p>b</p></section>c | <section class="h">a<p>b</p></section>c
			<div class=n />a</div>b | <div class="n">a</div>b
			<span/>a</span>b | <span>a</span>b
			<a/>a</a>b | <a>a</a>b
			<p/>a<div>b</div> | <p>a</p><div>b</div>
			<ul><li/>a<li>b</ul> | <ul><li>a</li><li>b</li></ul>
			<div><x-a/>t</div>b | <div><x-a>t</x-a></div>b
			<div><fb:like/>t</div>b | <div><fb:like>t</fb:like></div>b
			# The slash still closes svg and math elements and their children, and void elements stay empty (2026-12-20, copper4 round 92, spectrio.com)
			<svg><g/><path d="M0"/></svg>b | <svg><g></g><path d="M0"></path></svg>b
			<math><mi/></math>b | <math><mi></mi></math>b
			<math><math/><mi/>x</math><span/>y | <math><math></math><mi></mi>x</math><span>y</span>
			<svg/><math/>t | <svg></svg><math></math>t
			<br/>a<img/>b | <br>a<img>b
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
			# Any other end tag (span, noscript, label ...) is ignored while a special element is open above its start tag (unas.eu)
			<noscript><div class=l></noscript>x<noscript></div></noscript>y | <noscript><div class="l">x<noscript></noscript></div></noscript>y
			<span class=x><div>a</span>b</div>c | <span class="x"><div>ab</div>c</span>
			<label><div>a</label>b</div>c | <label><div>ab</div>c</label>
			<span><b>a</span>b | <span><b>a</b></span><b>b</b>
			# An HTML mi, desc or foreignObject is not special: only the MathML and SVG ones are (codex review)
			<span class=h><mi></span>x | <span class="h"><mi></mi></span>x
			<span class=h><desc></span>x | <span class="h"><desc></desc></span>x
			<span class=h><math><mi></span>x | <span class="h"><math><mi>x</mi></math></span>
			<span class=h><svg><desc></span>x | <span class="h"><svg><desc>x</desc></svg></span>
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
			# A line feed right after the start tag of a textarea, a pre or a listing is dropped
			<textarea>&#10;x</textarea>y | <textarea>x</textarea>y
			<textarea>&#10;</textarea>y | <textarea></textarea>y
			<pre>&#10;x</pre>y | <pre>x</pre>y
			<listing>&#10;x</listing>y | <listing>x</listing>y
			# A self-closing title inside svg is an element; it took the rest of the document as its text (2026-11-25, Spring's documentation)
			<p>a</p><svg><title/><path d="M0"/></svg><p>b</p> | <p>a</p><svg><title></title><path d="M0"></path></svg><p>b</p>
			<svg><svg></svg><title/><g></g></svg><p>b</p> | <svg><svg></svg><title></title><g></g></svg><p>b</p>
			<div><svg><title>t</title><title/></svg></div>b | <div><svg><title>t</title><title></title></svg></div>b
			# So is a style, which svg files saved by drawing programs have; one outside svg is not (2026-12-29)
			<p>a</p><svg><style/><path d="M0"/></svg><p>b</p> | <p>a</p><svg><style></style><path d="M0"></path></svg><p>b</p>
			<svg><defs><style id=s /></defs><g/></svg><p>b</p> | <svg><defs><style id="s"></style></defs><g></g></svg><p>b</p>
			<svg><style/><style>x</style></svg><p>b</p> | <svg><style></style><style>x</style></svg><p>b</p>
			<svg><g/></svg><style/><p>b</p></style><p>c</p> | <svg><g></g></svg><style><p>b</p></style><p>c</p>
			# The end tag of an element the balancer does not know closes the open one of its name, not the nearest unknown
			# one: </svg> after an unclosed path closed only the path, and the rest of the document stayed in the svg
			# (2026-11-26, Shopify's theme demo)
			<p>a</p><svg><path d="M0"></svg><div>b</div> | <p>a</p><svg><path d="M0"></path></svg><div>b</div>
			<svg><symbol id=x><path d="M0"></symbol></svg><div>b</div> | <svg><symbol id="x"><path d="M0"></path></symbol></svg><div>b</div>
			<image src=a>b<p><IMAGE src=c>d</p> | <img src="a">b<p><img src="c">d</p>
			<svg><image href=a></image></svg><image src=b>c | <svg><image href="a"></image></svg><img src="b">c
			<svg><linearGradient id=g><stop offset=0></linearGradient></svg>b | <svg><lineargradient id="g"><stop offset="0"></stop></lineargradient></svg>b
			<x-a><x-b>t</x-a>u | <x-a><x-b>t</x-b></x-a>u
			<x-a>t</x-b>u</x-a>v | <x-a>tu</x-a>v
			# A label in a label stays in it (2026-12-19, gsmpunt.nl's colour filters)
			<div class=h><label><div><input><label for=a>S</label><span>T</span></div></label></div>b | <div class="h"><label><div><input><label for="a">S</label><span>T</span></div></label></div>b
			<label>a<label>b</label>c</label>d | <label>a<label>b</label>c</label>d
			# A < right before the end tag is text; neko 4 lost the end tag with it, and the rest of the document became the
			# text of the element (2026-12-23, measured round 68 of COPPER 4, schneevonmorgen.com's <title>)
			<style>a<</style><p>b</p> | <style>a<</style><p>b</p>
			<textarea>a<</textarea>b | <textarea>a<</textarea>b
			<svg><title>a<</title></svg><p>b</p> | <svg><title>a<</title></svg><p>b</p>
			# A slash between attributes is skipped; neko 4 dropped the attributes after it (2026-12-23, damnet.com)
			<img src="a"/ width="30">t | <img src="a" width="30">t
			# The first of two attributes with one name counts
			<p id=a id=b>t</p> | <p id="a">t</p>
			# An address, a dt and the inline elements hold the blocks and list items that start in them (2026-12-26, COPPER
			# 4's rounds 131 to 140: the legacy rules closed or split them, so "address div", "dt h3" and "a li" matched
			# nothing)
			<footer><address><div>a</div><ul><li>b</li></ul></address></footer>c | <footer><address><div>a</div><ul><li>b</li></ul></address></footer>c
			<dl><dt><h3>a</h3>b</dt><dd>c</dd></dl> | <dl><dt><h3>a</h3>b</dt><dd>c</dd></dl>
			<ul><a href="1"><li>a</li></a><a href="2"><li>b</li></a></ul>c | <ul><a href="1"><li>a</li></a><a href="2"><li>b</li></a></ul>c
			<b>a<li>b</li>c</b>d | <b>a<li>b</li>c</b>d
			<abbr>a<li>b</li></abbr>c | <abbr>a<li>b</li></abbr>c
			<li>a<section>b<li>c</li>d</section>e</li>f | <li>a<section>b<li>c</li>d</section>e</li>f
			<dl><dt>a<dd>b<div>c<dt>d</dl>e | <dl><dt>a</dt><dd>b<div>c</div></dd><dt>d</dt></dl>e
			<h2>a<span>b<h3>c</h3></span></h2>d | <h2>a<span>b<h3>c</h3></span></h2>d
			<h2>a<h3>b</h3>c | <h2>a</h2><h3>b</h3>c
			# A legend, a map in a map and an area stand anywhere
			<form><legend>a</legend>b</form> | <form><legend>a</legend>b</form>
			<div style="x"><legend>a<div>b</div></legend>c</div> | <div style="x"><legend>a<div>b</div></legend>c</div>
			<fieldset><div><legend>a</legend>b</div></fieldset> | <fieldset><div><legend>a</legend>b</div></fieldset>
			<map>a<map>b</map>c</map>d | <map>a<map>b</map>c</map>d
			# Formatting elements a start tag closes on its way come back
			<p><b>a<div>b</div>c | <p><b>a</b></p><div><b>b</b></div><b>c</b>
			<p><font color="red">a<p>b | <p><font color="red">a</font></p><p><font color="red">b</font></p>
			<li><i>a<li>b | <li><i>a</i></li><li><i>b</i></li>
			<p>a<b>b<hr>c</b>d | <p>a<b>b</b></p><hr><b>c</b>d
			<button><b>a<button>c</button>d | <button><b>a</b></button><b><button>c</button>d</b>
			# ... three of the same at most (the "Noah's Ark clause")
			<p><b>1<p><b>2<p><b>3<p><b>4<p><b>5<p>6 | <p><b>1</b></p><p><b><b>2</b></b></p><p><b><b><b>3</b></b></b></p><p><b><b><b><b>4</b></b></b></b></p><p><b><b><b><b>5</b></b></b></b></p><p><b><b><b>6</b></b></b></p>
			<p><font size="1">1<p><font size="2">2<p><font size="1">3<p>4 | <p><font size="1">1</font></p><p><font size="1"><font size="2">2</font></font></p><p><font size="1"><font size="2"><font size="1">3</font></font></font></p><p><font size="1"><font size="2"><font size="1">4</font></font></font></p>
			# ... in a list item, not round it: an a left open (ncert.nic.in)
			<ul><li><a href="1">a</li><li><a href="2">b</a></li></ul> | <ul><li><a href="1">a</a></li><li><a href="2">b</a></li></ul>
			<dl><dt><b>a</dt><dd>c</dd></dl> | <dl><dt><b>a</b></dt><dd><b>c</b></dd></dl>
			# The end tags of list and definition items go through what is open in them
			<dl><dd><div>a</dd>b</dl> | <dl><dd><div>a</div></dd>b</dl>
			<ul><li><section>a</li>b</ul> | <ul><li><section>a</section></li>b</ul>
			<dl><dd>a<ul>b</dd>c</dl>d | <dl><dd>a<ul>b</ul></dd>c</dl>d
			<ul><li>a<ul>b</li>c</ul>d</ul>e | <ul><li>a<ul>bc</ul>d</li></ul>e
			<dl><dt>a</dd>b</dl>c | <dl><dt>ab</dt></dl>c
			<div><address>a</div>b | <div><address>a</address></div>b
			# A p ends in button scope, and a template does not end it
			<p>a<button>b</p>c</button>d | <p>a<button>b<p></p>c</button>d</p>
			<p>a<span>b<template>c</template>d</span>e</p>f | <p>a<span>b<template>c</template>d</span>e</p>f
			<p>a<hgroup>b</hgroup>c | <p>a</p><hgroup>b</hgroup>c
			<p>a<search>b</search>c | <p>a</p><search>b</search>c
			# HTML ends an svg or a math left open (the rest of the page was taken for a part of the picture)
			<svg><g><path></path><text>a<div>b<p>c</div>d | <svg><g><path></path><text>a</text></g></svg><div>b<p>c</p></div>d
			<math><mi>a</mi><p>b | <math><mi>a</mi></math><p>b</p>
			<svg><desc><div>a</div></desc><text>b</text></svg>c | <svg><desc><div>a</div></desc><text>b</text></svg>c
			<svg><title>a<b>b</b></title><a>c</a></svg>d | <svg><title>a<b>b</b></title><a>c</a></svg>d
			<table><tr><td><svg><g><b>a</b><td>b</table>c | <table><tbody><tr><td><svg><g></g></svg><b>a</b></td><td>b</td></tr></tbody></table>c
			""")
	void sameTreeAsChrome(final String html, final String chrome) throws Exception {
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "legacy.xml, html4.xml from body");
	}

	/**
	 * Every element that is closed properly keeps what it holds, two levels deep, but for the pairs the HTML Standard
	 * closes (2026-12-26: comparing all of them with Chrome found address, dt, legend and thirteen inline elements that did
	 * not).
	 */
	@Test
	void properlyClosedElementsNest() throws Exception {
		final java.util.Set<String> headings = java.util.Set.of("h1", "h2", "h6");
		final java.util.Set<String> inP = java.util.Set.of("a", "abbr", "b", "bdi", "button", "cite", "code", "data", "del",
				"dfn", "em", "font", "i", "ins", "kbd", "label", "legend", "map", "mark", "noscript", "object", "output", "q",
				"ruby", "s", "samp", "small", "span", "strike", "strong", "sub", "sup", "template", "time", "tt", "u", "var",
				"video", "x-y");
		final java.util.List<String> names = new java.util.ArrayList<String>(inP);
		names.addAll(java.util.List.of("address", "article", "aside", "blockquote", "center", "dd", "details", "dialog",
				"div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h6", "header", "hgroup",
				"li", "main", "menu", "nav", "ol", "p", "pre", "search", "section", "summary", "ul"));
		for (final String outer : names) {
			for (final String inner : names) {
				if (outer.equals(inner) && java.util.Set.of("a", "button", "form", "li").contains(outer)
						|| headings.contains(outer) && headings.contains(inner)
						|| (outer.equals("dd") || outer.equals("dt")) && (inner.equals("dd") || inner.equals("dt"))
						|| outer.equals("p") && !inP.contains(inner)) {
					continue;
				}
				final String html = "<" + outer + ">a<" + inner + ">b</" + inner + ">c</" + outer + ">d";
				assertEquals(html, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
				assertEquals(html, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "html4.xml from body");
			}
		}
	}

	/**
	 * Media written self-closing end at once, unlike in Chrome, which takes what follows as their fallback content and
	 * does not draw it: the text after them stays visible (2026-12-20, copper4 round 92, spectrio.com).
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<video src=v />t | <video src="v"></video>t
			<audio/>t | <audio></audio>t
			<canvas/>t | <canvas></canvas>t
			<object/>t | <object></object>t
			""")
	void selfClosingMediaEndAtOnce(final String html, final String expected) throws Exception {
		assertEquals(expected, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
		assertEquals(expected, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
		assertEquals(expected, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "legacy.xml, html4.xml from body");
	}

	/**
	 * An isindex, which neko does not know, is empty as the tables say, written self-closing or not: it stayed open once
	 * unknown elements written self-closing did, and its field moved after the rest of the form (2026-12-20, copper4's
	 * gate, 180-FORM.html).
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<isindex prompt=p /><b>t</b> | <isindex prompt="p"></isindex><b>t</b>
			<isindex prompt=p><b>t</b> | <isindex prompt="p"></isindex><b>t</b>
			""")
	void isindexIsEmpty(final String html, final String expected) throws Exception {
		assertEquals(expected, body("", html, "legacy.xml"), "legacy.xml");
		assertEquals(expected, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
	}

	/** An hgroup closes an open paragraph as a div does (its entry in html4.xml, which neko's names lacked). */
	@Test
	void hgroupClosesParagraph() throws Exception {
		assertEquals("<p>a</p><hgroup><h1>b</h1></hgroup>",
				body("<!DOCTYPE html>", "<p>a<hgroup><h1>b</h1></hgroup>", "html4.xml"));
	}

	/**
	 * The end tag of a formatting element keeps open only the formatting elements and the special ones (div, p, li ...)
	 * opened inside it, as the adoption agency does; a span, label or custom element ends for good. A template is a
	 * marker the formatting elements inside it do not cross. Reopened, a hidden span closed by </a> hid the rest of the
	 * page, and each </b> reopened every span inside (2026-12-20, codex review of the self-closing change).
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
			<b><span class=h>X</b>V | <b><span class="h">X</span></b>V
			<a href=#><span class=h>X</a>V | <a href="#"><span class="h">X</span></a>V
			<b><i><span>X</b>V | <b><i><span>X</span></i></b><i>V</i>
			<b><my-card>X</b>Y | <b><my-card>X</my-card></b>Y
			<b/><b/><span/><span/>X</b></b>Y | <b><b><span><span>X</span></span></b></b>Y
			<a href=#><label>X</a>V | <a href="#"><label>X</label></a>V
			<p><b><span>X</p>V | <p><b><span>X</span></b></p><b>V</b>
			<b><span style="display:none" />X</b>VISIBLE | <b><span style="display:none">X</span></b>VISIBLE
			<template><b>X</template>V | <template><b>X</b></template>V
			<template><b style="display:none" />X</template>VISIBLE | <template><b style="display:none">X</b></template>VISIBLE
			<template><p><b>X</p></template>V | <template><p><b>X</b></p></template>V
			<b><svg><g><text>X</b>Y | <b><svg><g><text>X</text></g></svg></b>Y
			<p><b style="display:none">X</p><template></template>Y | <p><b style="display:none">X</b></p><template></template><b style="display:none">Y</b>
			<p><b class=k>X</p></template>Y | <p><b class="k">X</b></p><b class="k">Y</b>
			<p><b class=k>X</p><template><i>T</template>Y | <p><b class="k">X</b></p><template><i>T</i></template><b class="k">Y</b>
			<template><div><p><b style="display:none">X</p><template></div></template></template>Y | <template><div><p><b style="display:none">X</b></p><template></template></div></template>Y
			<p><b hidden>X<table><td>V</table>Y | <p><b hidden="">X</b></p><table><tbody><tr><td>V</td></tr></tbody></table><b hidden="">Y</b>
			<p><b class=k>X<table><td>V</table></b>Y | <p><b class="k">X</b></p><table><tbody><tr><td>V</td></tr></tbody></table>Y
			<p><b class=k>X</p><table><td><table><td><p><i>V</table></table>Y | <p><b class="k">X</b></p><table><tbody><tr><td><table><tbody><tr><td><p><i>V</i></p></td></tr></tbody></table></td></tr></tbody></table><b class="k">Y</b>
			""")
	void formattingEndClosesTheRestForGood(final String html, final String chrome) throws Exception {
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "legacy.xml, html4.xml from body");
	}

	/**
	 * The start tags of form, center, xmp, figcaption and summary close an open p, as Chrome does, and what the p left
	 * open with it: a hidden span written self-closing hid the form (2026-12-20, codex's second review).
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
			<p>A<span style="display:none" /><form>V</form>Z | <p>A<span style="display:none"></span></p><form>V</form>Z
			<p>A<span style="display:none" /><center>V</center>Z | <p>A<span style="display:none"></span></p><center>V</center>Z
			<p>A<span style="display:none" /><xmp>V</xmp>Z | <p>A<span style="display:none"></span></p><xmp>V</xmp>Z
			<p>A<span style="display:none" /><figcaption>V</figcaption>Z | <p>A<span style="display:none"></span></p><figcaption>V</figcaption>Z
			<p>A<span style="display:none" /><summary>V</summary>Z | <p>A<span style="display:none"></span></p><summary>V</summary>Z
			<p>A<button><form>V</form></button>Z | <p>A<button><form>V</form></button>Z</p>
			<table><tr><td><p>A<form>V</form></td></tr></table>Z | <table><tbody><tr><td><p>A</p><form>V</form></td></tr></tbody></table>Z
			<p>A<object><form>X</form></object>Y | <p>A<object><form>X</form></object>Y</p>
			""")
	void blocksCloseTheP(final String html, final String chrome) throws Exception {
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml"), "legacy.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "html4.xml"), "html4.xml");
		assertEquals(chrome, body("<!DOCTYPE html>", html, "legacy.xml>html4.xml"), "legacy.xml, html4.xml from body");
	}

	/**
	 * A table in a p of a document in quirks mode, and a template, bound the p a form closes (codex's third review;
	 * html4.xml lets a template close the p itself).
	 */
	@Test
	void formStopsAtATableOrATemplate() throws Exception {
		assertEquals("<p style=\"display:none\"><table><form></form></table>Y</p>Z",
				body("", "<p style=\"display:none\"><table><form></form></table>Y</p>Z", "legacy.xml"));
		assertEquals("<p>A<template><form>X</form></template>Y</p>",
				body("<!DOCTYPE html>", "<p>A<template><form>X</form></template>Y", "legacy.xml"));
	}

	/** Each </b> no longer reopens every span opened inside the b's: the output grows with the input. */
	@Test
	void formattingEndDoesNotSquareTheOutput() throws Exception {
		final int n = 2000;
		final String html = "<b/>".repeat(n) + "<span/>".repeat(n) + "X" + "</b>".repeat(n) + "Y";
		final String out = body("<!DOCTYPE html>", html, "legacy.xml>html4.xml");
		final String expected = "<b>".repeat(n) + "<span>".repeat(n) + "X" + "</span>".repeat(n) + "</b>".repeat(n) + "Y";
		// The lengths first: a square of copies would make the message of the string comparison tens of megabytes
		assertEquals(expected.length(), out.length());
		assertEquals(expected, out);
	}

	/**
	 * An element written before the body start tag and ended after it, where foliojet switches to html4.xml (which
	 * knows mark and time; legacy.xml does not), still ends at its end tag (2026-12-20, codex review).
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
			<head></head><mark style="display:none" /><body></mark><p>VISIBLE</p> | [] <mark style="display:none"></mark><p>VISIBLE</p>
			<head></head><mark class=m><body></mark><p>VISIBLE</p> | [] <mark class="m"></mark><p>VISIBLE</p>
			<head></head><time/><body>a</time>b | [] <time>a</time>b
			<head></head><mark style="display:none"><body><button>X</mark>Y</button> | [] <mark style="display:none"><button>XY</button></mark>
			<head></head><mark style="display:none"><body><p>X</mark>Y | [] <mark style="display:none"><p>XY</p></mark>
			<head></head><mark style="display:none"><body><form><span>X</form></mark>Y | [] <mark style="display:none"><form><span>X</span></form></mark>Y
			""")
	void endTagAfterTheSwitchAtTheBody(final String document, final String expected) throws Exception {
		assertEquals(expected,
				serializeBody("<!DOCTYPE html><html>" + document + "</html>", "legacy.xml>html4.xml", true));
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
			"<a href=x><b>1<a href=y>2</a></b></a> | <a href=\"x\"><b>1</b></a><b><a href=\"y\">2</a></b>",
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
	 * rules on the body's id and classes matched nothing.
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

	/** On bidster.net (2026-12-20) a tracking div moved the following style sheet past the body start. */
	@ParameterizedTest
	@ValueSource(strings = {
			"<div><img src=\"https://mc.yandex.ru/watch/1\" style=\"position:absolute;left:-9999px\"></div>",
			"<p>before <a href=\"#\"><span>nested</span></a> after</p>",
			"<div><noscript><p>nested</p></noscript>after</div>",
			"<object><span>fallback</span></object>",
			"before <custom-element>hidden</custom-element> after" })
	void closedHeadNoscriptKeepsTheStyleSheets(final String content) throws Exception {
		final String styles = "<link rel=\"stylesheet\" href=\"index.css\">"
				+ "<style>:root{--bg-dark:#101011}body{background:var(--bg-dark)}</style>";
		final String document = "<!DOCTYPE html><html><head><noscript>" + content + "</noscript>" + styles
				+ "</head><body class=dark>visible</body></html>";
		for (final String config : java.util.List.of("legacy.xml", "html4.xml", "legacy.xml>html4.xml")) {
			assertEquals("<noscript></noscript>" + styles, serializeSection(document, config, "head", false), config);
			assertEquals("[class=dark] " + content + "visible", serializeBody(document, config, true), config);
		}
	}

	/**
	 * A pre that starts on the line after its start tag has no empty first line; only the first line feed is dropped
	 * (2026-12-24: it was kept, the line feed in the source, not a character reference).
	 */
	@Test
	void lineFeedAfterPreStartTagIsDropped() throws Exception {
		assertEquals("<pre>a\nb</pre><pre>\nc</pre><pre>d</pre>",
				serializeBody("<pre>\na\nb</pre><pre>\n\nc</pre><pre>d</pre>", "legacy.xml", false));
		// Only as the first thing after the start tag: in or after a child element, or after a comment (which the
		// serializer leaves out), the line feed is content
		assertEquals("<pre><b>a</b>\nb</pre><pre>\nd</pre><pre><br>\ne</pre><pre><b>\nf</b></pre>", serializeBody(
				"<pre><b>a</b>\nb</pre><pre><!--c-->\nd</pre><pre><br>\ne</pre><pre><b>\nf</b></pre>", "legacy.xml",
				false));
	}

	/**
	 * Metadata after a stray element in the head goes to the head while the body waits (2026-12-25, copper4 round 116,
	 * tireguru.net: the custom properties of :root came after the body's start). Expected: the head, then the body.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<head><p>s</p><style>:root{--a:red}</style><link href=a.css><meta name=m><base href=/><title>t</title></head><body class=k>x | <style>:root{--a:red}</style><link href="a.css"><meta name="m"><base href="/"><title>t</title> | [class=k] <p>s</p>x
			<head><div><style>a{}</style><b>s</b><style>b{}</style></div><style>c{}</style></head><body class=k>x | <style>a{}</style><style>b{}</style><style>c{}</style> | [class=k] <div><b>s</b></div>x
			<head><noscript><p>s</p><style>a{}</style>n</noscript><style>b{}</style></head><body class=k>x | <noscript><style>a{}</style></noscript><style>b{}</style> | [class=k] <p>s</p>nx
			<head><div>s<style>a{}</style><template><style>t{}</style><template></template><style>u{}</style></template><style>b{}</style></head><body class=k>x | <style>a{}</style><style>b{}</style> | [class=k] <div>s<template><style>t{}</style><template></template><style>u{}</style></template>x</div>
			<head><noscript><p>s</p><svg><title>g</title><style>g{}</style></svg><style>a{}</style></noscript></head><body class=k>x | <noscript><style>a{}</style></noscript> | [class=k] <p>s</p><svg><title>g</title><style>g{}</style></svg>x
			<head></head><p>s</p><style>a{}</style><body class=k>x<style>b{}</style> | <style>a{}</style> | [class=k] <p>s</p>x<style>b{}</style>
			<head><p>s</p><title/>t</title></head><body class=k>x | <title>t</title> | [class=k] <p>s</p>x
			<head><p>s</p><link href=a.css /><style>a{} | <link href="a.css"><style>a{}</style> | [] <p>s</p>
			""")
	void metadataAfterStrayContentGoesToTheHead(final String document, final String head, final String body)
			throws Exception {
		for (final String config : java.util.List.of("legacy.xml", "html4.xml", "legacy.xml>html4.xml")) {
			final String html = "<!DOCTYPE html><html>" + document;
			assertEquals(head, serializeSection(html, config, "head", false), config);
			assertEquals(body, serializeBody(html, config, true), config);
		}
	}

	/** The banner in an ad iframe has neither an explicit head nor a body start tag (2026-12-20). */
	@Test
	void headNoscriptBannerAtEndOfDocument() throws Exception {
		final String document = "<SCRIPT>impAwidth = 728;</SCRIPT>\n"
				+ "<NOSCRIPT><A HREF=\"x\" TARGET=\"_top\"><IMG SRC=\"ad.gif\" WIDTH=\"728\" HEIGHT=\"90\" BORDER=\"0\"></A></NOSCRIPT>";
		assertEquals("<a href=\"x\" target=\"_top\"><img src=\"ad.gif\" width=\"728\" height=\"90\" border=\"0\"></a>",
				serializeBody(document, "legacy.xml", false));
	}

	/** Keep head metadata and direct trackers separate from visible fallback content (2026-12-20). */
	@ParameterizedTest
	@ValueSource(strings = { "legacy.xml", "html4.xml", "legacy.xml>html4.xml" })
	void headNoscriptKeepsDirectTrackersInHead(final String config) throws Exception {
		final String trackers = "<img src=\"pixel\"><iframe src=\"tracker\">fallback</iframe>";
		final String document = "<head><noscript>" + trackers + "<p>first</p></noscript><meta name=\"m\">"
				+ "</head><body class=\"k\">tail";
		assertEquals("<noscript>" + trackers + "</noscript><meta name=\"m\">",
				serializeSection(document, config, "head", false));
		assertEquals("[class=k] <p>first</p>tail", serializeBody(document, config, true));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<noscript><p>Sorry, your browser does not support JavaScript.</p></noscript><head><title>t</title></head><body>tail | [] <p>Sorry, your browser does not support JavaScript.</p>tail
			<head></head><noscript><div>X</div></noscript><body>tail | [] <noscript><div>X</div></noscript>tail
			<head><noscript>first</noscript><style>p{}</style><noscript><p>second</p></noscript></head><body class=k>tail | [class=k] first<p>second</p>tail
			<head><noscript>first</noscript></head><div>next</div> | [] first<div>next</div>
			<head><noscript><p>first</p></noscript></head>next | [] <p>first</p>next
			<head><noscript>first</noscript></head>next<body class=k>tail | [class=k] firstnexttail
			<head><noscript>first</noscript></head><noscript>next</noscript><body class=k>tail | [class=k] first<noscript>next</noscript>tail
			<head><noscript><div>first</div></head><body id=b><p>next</p> | [id=b] <div>first</div><p>next</p>
			<head><noscript><p>first</p><body id=b>next | [id=b] <p>first</p>next
			<head><noscript><p>first</p></head></noscript><body id=b>next | [id=b] <p>first</p>next
			<head><noscript><div>first</div><p>last | [] <div>first</div><p>last</p>
			<head><noscript>plain text | [] plain text
			<head><noscript><div>first</noscript></head><body>visible | [] <div>firstvisible</div>
			<head><noscript><svg><title/><path/></svg></noscript><title>title</title></head><body>visible | [] <svg><title></title><path></path></svg>visible
			<head><noscript><img src=x><iframe src=y></iframe></head><body>visible | [] visible
			<head><noscript></head><div>visible</div></noscript><body>tail | [] <div>visible</div>tail
			<head><noscript><div>first</div></noscript><noscript><p>visible</p><body>tail | [] <div>first</div><p>visible</p>tail
			<head></head><body><noscript><div><span>visible</span></div></noscript> | [] <noscript><div><span>visible</span></div></noscript>
			""")
	void noscriptRecoveryAndBodyContent(final String document, final String expected) throws Exception {
		for (final String config : java.util.List.of("legacy.xml", "html4.xml", "legacy.xml>html4.xml")) {
			assertEquals(expected, serializeBody("<!DOCTYPE html><html>" + document + "</html>", config, true), config);
		}
	}

	@Test
	void headNoscriptStopsWaitingAtTheBodyBudget() throws Exception {
		for (final String content : java.util.List.of("x".repeat(257), "<img>".repeat(4096))) {
			this.assertBody("<head><noscript><div>" + content + "</div></noscript><body class=late>tail",
					"[] <div>" + content + "</div>tail");
		}
		// Each part fits alone. Together they exhaust the same budget (2026-12-20).
		for (final String part : java.util.List.of("x".repeat(129), "<img>".repeat(2048))) {
			final String content = "<div>" + part + "</div>";
			this.assertBody("<head>" + ("<noscript>" + content + "</noscript>").repeat(2) + "<body class=late>tail",
					"[] " + content + content + "tail");
		}
	}

	/** A tracking pixel inside a p in a head noscript cost the body its class (2026-12-19, mdw.ac.at). */
	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"<head><p>one</p></head><body id=a class=boxed><p>two</p> | [id=a class=boxed] <p>one</p><p>two</p>",
			"<head><div id=d><img src=x></div></head><body class=k>y | [class=k] <div id=\"d\"><img src=\"x\"></div>y",
			"<head><img src=x> <img src=y></head><body class=k>z | [class=k] <img src=\"x\"> <img src=\"y\">z",
			"<head><noscript><p><img src=x.png alt=\"\"></p></noscript> <style>.boxed .t{color:red}</style>"
					+ "<link href=a.css></head><body class=boxed><p class=t>TEXT</p>"
					+ " | [class=boxed] <p><img src=\"x.png\" alt=\"\"></p><p class=\"t\">TEXT</p>",
			"<head><noscript><p><img src=x.png alt=\"\"></p> <style>.boxed .t{color:red}</style>"
					+ "<link href=a.css></head><body class=boxed><p class=t>TEXT</p>"
					+ " | [class=boxed] <p><img src=\"x.png\" alt=\"\"></p> <p class=\"t\">TEXT</p>",
			"<head><style>.boxed .t{color:red}</style></head><body class=boxed><p class=t>TEXT</p>"
					+ " | [class=boxed] <p class=\"t\">TEXT</p>",
			"<head><p></p><script src=\"x\"/><img></head><body class=k>y | [class=k] <p></p><script src=\"x\"></script><img>y",
			"<head><math><mi/>x</math><span/>y</span></head><body class=k>z | [class=k] <math><mi></mi>x</math><span>y</span>z",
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
	void scriptTextDoesNotCountAsBodyText() throws Exception {
		final String prefix = "<img><script>" + "x".repeat(1024) + "</script>";
		this.assertBody("<head>" + prefix + "</head><body class=k>y", "[class=k] " + prefix + "y");
	}

	@Test
	void emptyElementsAloneAlsoBoundTheWaitForBody() throws Exception {
		final StringBuilder images = new StringBuilder();
		for (int i = 0; i < 4096; ++i) {
			images.append("<img>");
		}
		this.assertBody("<head>" + images + "</head><body class=late>tail", "[] " + images + "tail");
		final String svg = "<svg>" + "<g></g>".repeat(2048) + "</svg>";
		this.assertBody("<head>" + svg + "</head><body class=late>tail", "[] " + svg + "tail");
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

	/**
	 * An svg in the head waits for the body tag, whose class and id are the body's (2026-12-29, copper4 round 149,
	 * aegpresents.com: a sheet of icons in the head). Metadata after it stays in the head, its own does not.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<head><svg><symbol id=i><path d=M0 /></symbol></svg><style>a{}</style></head><body class=k>x | <style>a{}</style> | [class=k] <svg><symbol id="i"><path d="M0"></path></symbol></svg>x
			<head><svg><title>g</title><style>g{}</style></svg><title>t</title></head><body id=a>x | <title>t</title> | [id=a] <svg><title>g</title><style>g{}</style></svg>x
			<head><svg/><style>a{}</style></head><body class=k>x | <style>a{}</style> | [class=k] <svg></svg>x
			<head><div><svg><path/></svg></div><link href=a.css></head><body class=k>x | <link href="a.css"> | [class=k] <div><svg><path></path></svg></div>x
			<head><svg><desc>LONG</desc></svg></head><body class=k>x | '' | [class=k] <svg><desc>LONG</desc></svg>x
			# An svg element named template is no template of HTML: what is in it stays there
			<head><svg><template><path/><style>g{}</style></template></svg><style>a{}</style></head><body class=k>x | <style>a{}</style> | [class=k] <svg><template><path></path><style>g{}</style></template></svg>x
			""")
	void svgInHeadWaitsForTheBodyTag(final String document, final String head, final String body) throws Exception {
		final String text = "long ".repeat(100).trim();
		this.metadataAfterStrayContentGoesToTheHead(document.replace("LONG", text), head, body.replace("LONG", text));
	}

	/** A title or style whose text ends with a {@code <} ends at its end tag (see {@link #sameTreeAsChrome}). */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			<head><title>a<</title></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			<head><style>p{}<</style></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			<head><title>a<<</title><style>p{}</style></head><body class=k><p>x</p></body> | [class=k] <p>x</p>
			""")
	void rawTextEndsAfterALessThanSign(final String document, final String expected) throws Exception {
		this.assertBody(document, expected);
	}

	/**
	 * The encoding of a byte stream comes from its meta element anywhere in the head, as in Chrome: after a style sheet
	 * larger than the 64 KB neko 5 keeps by default, and after text (2026-12-23, the change to neko 5).
	 */
	@ParameterizedTest
	@ValueSource(strings = { "", "<title>t</title>;", "<style>STYLE</style>" })
	void metaCharsetAnywhereInTheHead(final String before) throws Exception {
		final String document = "<!DOCTYPE html><html><head>" + before.replace("STYLE", "a{}".repeat(50_000))
				+ "<meta charset=utf-8></head><body><p>\u65e5\u672c</p></body></html>";
		final StringBuilder text = new StringBuilder();
		final SAXParser parser = new SAXParser();
		parser.setProperty("http://cyberneko.org/html/properties/default-encoding", "ISO-2022-JP");
		parser.setContentHandler(new DefaultHandler() {
			private boolean paragraph;

			@Override
			public void startElement(final String uri, final String local, final String qName, final Attributes atts) {
				this.paragraph = qName.equalsIgnoreCase("p");
			}

			@Override
			public void characters(final char[] ch, final int start, final int length) {
				if (this.paragraph) {
					text.append(ch, start, length);
				}
			}
		});
		parser.parse(new InputSource(
				new java.io.ByteArrayInputStream(document.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
		assertEquals("\u65e5\u672c", text.toString());
	}

	/**
	 * An unknown element before the head opens the body, as in Chrome; it used to be started before the body and ended in
	 * it (2026-12-24, the names that neko 5 dropped, such as xml and blink, came to it too). The html start tag written
	 * wrong ({@code <html">}) opens no body: the style after it stays in the head.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			body | <html><x-app>a</x-app><p>b</p></html> | <x-app>a</x-app><p>b</p>
			body | <x-app>a</x-app><p>b</p> | <x-app>a</x-app><p>b</p>
			body | <html><xml style="display:none">a</xml><p>b</p></html> | <xml style="display:none">a</xml><p>b</p>
			body | <blink>a</blink><p>b</p> | <blink>a</blink><p>b</p>
			body | <html><hgroup><h1>a</h1></hgroup><p>b</p></html> | <hgroup><h1>a</h1></hgroup><p>b</p>
			head | <html"><style>p{}</style><title>t</title><p>b</p></html> | <style>p{}</style><title>t</title>
			""")
	void unknownElementBeforeTheHeadOpensTheBody(final String section, final String document, final String expected)
			throws Exception {
		for (final String config : new String[] { "legacy.xml", "html4.xml" }) {
			assertEquals(expected, serializeSection(document, config, section, false), config);
		}
	}

	/**
	 * An svg left open by a document that ended in an exception is not open in the next one (2026-12-24). The balancer holds
	 * this one back until it knows where the body starts, so it is not on its stack to be closed.
	 */
	@Test
	void svgOfAFailedDocumentIsNotOpenInTheNext() throws Exception {
		final StringBuilder names = new StringBuilder();
		final SAXParser parser = new SAXParser();
		parser.setProperty("http://cyberneko.org/html/properties/filters",
				new org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentFilter[] { new TagBalancer() });
		parser.setContentHandler(new DefaultHandler() {
			@Override
			public void startElement(final String uri, final String local, final String qName, final Attributes atts) {
				names.append(qName.toLowerCase()).append(' ');
			}
		});
		final java.io.Reader failing = new java.io.Reader() {
			private final StringReader start = new StringReader("<head><noscript><svg>");

			@Override
			public int read(final char[] buffer, final int offset, final int length) throws java.io.IOException {
				final int count = this.start.read(buffer, offset, length);
				if (count < 0) {
					throw new java.io.IOException("lost");
				}
				return count;
			}

			@Override
			public void close() {
				// nothing to close
			}
		};
		org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
				() -> parser.parse(new InputSource(failing)));
		names.setLength(0);
		parser.parse(new InputSource(new StringReader("<head><title><p>a</p></title></head><body>b</body>")));
		assertEquals("html head title body ", names.toString());
	}

	/**
	 * The sets of the tables hold no name that neko does not know: it would stand for every unknown element. neko 5
	 * dropped blink, which the end tag of a table closes and a param splits.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "legacy.xml", "html4.xml" })
	void namesNekoDoesNotKnowAreNotEveryUnknownElement(final String config) {
		final ElementProps props = ElementProps.getElementProps(config);
		final short unknown = org.htmlunit.cyberneko.HTMLElements.UNKNOWN;
		assertFalse(props.getElementProp(org.htmlunit.cyberneko.HTMLElements.TABLE)
				.contains(ElementProps.SET_CLOSE_CLOSES, unknown));
		assertFalse(props.getElementProp(org.htmlunit.cyberneko.HTMLElements.PARAM)
				.contains(ElementProps.SET_OPEN_SPLITS, unknown));
		assertTrue(props.getElementProp(org.htmlunit.cyberneko.HTMLElements.TD)
				.contains(ElementProps.SET_CLOSE_CLOSES, unknown));
	}

	/** The body's attributes and the elements and text in it, after the balancer. */
	private void assertBody(final String document, final String expected) throws Exception {
		assertEquals(expected, serializeBody("<!DOCTYPE html><html>" + document + "</html>", "legacy.xml", true));
	}
}
