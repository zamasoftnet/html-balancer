package org.htmlunit.cyberneko;

import java.io.IOException;

import org.htmlunit.cyberneko.HTMLElements.Element;
import org.htmlunit.cyberneko.HTMLTagBalancer.Info;
import org.htmlunit.cyberneko.io.PlaybackInputStream;
import org.htmlunit.cyberneko.xerces.xni.QName;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLParserConfiguration;

/**
 * neko's scanner, adjusted for a configuration that leaves neko's own tag balancer out ({@code
 * net.zamasoft.balancer.SAXParser}). It is in neko's package because the constructor of {@link HTMLScanner} and the
 * members used here are not public: when neko changes them, the build fails. Until neko 5 (2026-12-23) reflection set a
 * private field of neko and did nothing when there was no such field, which would have gone unnoticed.
 *
 * @author MIYABE Tatsuhiko
 */
public final class BalancerScanner extends HTMLScanner {
	private static final Element SVG = new HTMLElements().getElement("svg");
	private static final QName SVG_NAME = new QName(null, "svg", "svg", null);

	private boolean svgOpen;

	public BalancerScanner(final HTMLConfiguration configuration) {
		super(configuration);
		this.fContentScanner = new ContentScanner() {
			/**
			 * neko 5 ignores a meta charset after text in the head, and reads the rest of the document in the default
			 * encoding. Browsers look for it up to the first body element (HTML Standard, prescan; Chrome goes on
			 * after the first 1024 bytes while it is in the head), as neko 4 did. The field is only asked here
			 * whether the head can still change the encoding: without it, the text does not end the head.
			 */
			@Override
			protected void scanCharacters() throws IOException {
				final PlaybackInputStream recorded = BalancerScanner.this.fByteStream;
				BalancerScanner.this.fByteStream = null;
				try {
					super.scanCharacters();
				} finally {
					BalancerScanner.this.fByteStream = recorded;
				}
			}
		};
	}

	/** A document that ended in an exception leaves its svg open; the next one starts without it. */
	@Override
	public void reset(final XMLParserConfiguration configuration) {
		super.reset(configuration);
		this.setSvgOpen(false);
	}

	/**
	 * Tells neko whether an svg element is open (2026-11-25). The scanner reads a title start tag as markup inside an svg,
	 * and otherwise reads everything up to the title end tag as the title's text. It asks neko's own tag balancer, which
	 * sees no element here, so a self-closing {@code <title/>} inside an inline svg (an icon of the Spring
	 * documentation) took the rest of the document as its text.
	 */
	public void setSvgOpen(final boolean open) {
		if (open == this.svgOpen) {
			return;
		}
		this.svgOpen = open;
		final HTMLTagBalancer.InfoStackWithOpenCounters elements = this.htmlConfiguration_
				.getTagBalancer().fElementStack;
		if (open) {
			elements.push(new Info(SVG, SVG_NAME));
		} else {
			elements.pop();
		}
	}
}
