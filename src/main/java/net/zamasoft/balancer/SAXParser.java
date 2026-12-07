package net.zamasoft.balancer;

import org.htmlunit.cyberneko.HTMLComponent;
import org.htmlunit.cyberneko.HTMLConfiguration;
import org.htmlunit.cyberneko.filters.NamespaceBinder;
import org.htmlunit.cyberneko.xerces.parsers.AbstractSAXParser;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentFilter;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentSource;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLConfigurationException;

/**
 * A SAXParser that uses a custom tag balancer.
 * 
 * @author MIYABE Tatsuhiko
 * @version $Id: SAXParser.java 1552 2018-04-26 01:43:24Z miyabe $
 */
public class SAXParser extends AbstractSAXParser {
	private static final String NAMESPACES = "http://xml.org/sax/features/namespaces";
	private static final String FILTERS = "http://cyberneko.org/html/properties/filters";

	public SAXParser() {
		super(new BalancerHTMLConfiguration());
		try {
			final TagBalancer balancer = new TagBalancer();
			XMLDocumentFilter[] filters = { balancer };
			this.setProperty(FILTERS, filters);
		} catch (Exception e) {
			// ignore
		}
	}

	/**
	 * neko's flag for an open svg element (2026-11-25). Its scanner reads a title start tag as markup while the flag is
	 * set, and otherwise reads everything up to the title end tag as the title's text. Only neko's own tag balancer sets
	 * the flag, and this configuration leaves that balancer out, so a self-closing {@code <title/>} inside an inline svg
	 * (an icon of the Spring documentation) took the rest of the document as its text. {@link TagBalancer} sets it
	 * instead; null when this version of neko has no such field.
	 */
	private static final java.lang.reflect.Field OPENED_SVG = openedSvg();

	private static java.lang.reflect.Field openedSvg() {
		try {
			final java.lang.reflect.Field field = org.htmlunit.cyberneko.HTMLTagBalancer.class
					.getDeclaredField("fOpenedSvg");
			field.setAccessible(true);
			return field.getType() == boolean.class ? field : null;
		} catch (final ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	private static class BalancerHTMLConfiguration extends HTMLConfiguration {
		/** neko's flag as its reset left it: true for a fragment parsed in an svg context. */
		private boolean svgContext;

		/**
		 * Whether the scanner reads what follows a self-closing script or iframe as markup (2026-12-07, see
		 * {@link TagBalancer#emptyElement}). The scanner looks at these features right after it reports the start tag,
		 * and the balancer turns them off again at the next start tag: a script with an end tag is read as text.
		 */
		private void honorSelfClosing(final boolean honor) {
			final org.htmlunit.cyberneko.HTMLScanner scanner = this.getDocumentScanner();
			scanner.setFeature(org.htmlunit.cyberneko.HTMLScanner.ALLOW_SELFCLOSING_SCRIPT, honor);
			scanner.setFeature(org.htmlunit.cyberneko.HTMLScanner.ALLOW_SELFCLOSING_IFRAME, honor);
		}

		private void setOpenedSvg(final boolean open) {
			try {
				OPENED_SVG.setBoolean(this.getTagBalancer(), this.svgContext || open);
			} catch (final IllegalAccessException e) {
				throw new IllegalStateException(e);
			}
		}

		protected void reset() throws XMLConfigurationException {
			for (HTMLComponent component : this.getHtmlComponents()) {
				component.reset(this);
			}
			try {
				this.svgContext = OPENED_SVG != null && OPENED_SVG.getBoolean(this.getTagBalancer());
			} catch (final IllegalAccessException e) {
				throw new IllegalStateException(e);
			}

			XMLDocumentSource source = this.getDocumentScanner();
			if (this.getFeature(NAMESPACES)) {
				NamespaceBinder namespaceBinder = this.getNamespaceBinder();
				source.setDocumentHandler(namespaceBinder);
				namespaceBinder.setDocumentSource(source);
				source = namespaceBinder;
			}

			XMLDocumentFilter[] filters = (XMLDocumentFilter[]) this.getProperty(FILTERS);
			if (filters != null) {
				for (XMLDocumentFilter filter : filters) {
					if (filter instanceof TagBalancer && OPENED_SVG != null) {
						((TagBalancer) filter).setSvgListener(this::setOpenedSvg);
					}
					if (filter instanceof TagBalancer balancer) {
						balancer.setSelfClosingListener(this::honorSelfClosing);
					}
					source.setDocumentHandler(filter);
					filter.setDocumentSource(source);
					source = filter;
				}
			}
			source.setDocumentHandler(this.getDocumentHandler());
		}
	}
}


