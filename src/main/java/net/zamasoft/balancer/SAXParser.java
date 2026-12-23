package net.zamasoft.balancer;

import org.htmlunit.cyberneko.BalancerScanner;
import org.htmlunit.cyberneko.HTMLComponent;
import org.htmlunit.cyberneko.HTMLConfiguration;
import org.htmlunit.cyberneko.HTMLScanner;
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

	private static class BalancerHTMLConfiguration extends HTMLConfiguration {
		BalancerHTMLConfiguration() {
			// neko 5 reads a document again in the encoding of its meta element only when that comes in the first 64 KB.
			// It can be further down, after an inline style sheet, and browsers read it anywhere in the head.
			this.setProperty(HTMLScanner.MAX_PLAYBACK_BYTES, Integer.MAX_VALUE);
		}

		/** Called by the constructor of the superclass. */
		@Override
		protected HTMLScanner createDocumentScanner() {
			return new BalancerScanner(this);
		}

		/**
		 * Whether the scanner reads what follows a self-closing script or iframe as markup (2026-12-07, see
		 * {@link TagBalancer#emptyElement}). The scanner looks at these features right after it reports the start tag,
		 * and the balancer turns them off again at the next start tag: a script with an end tag is read as text.
		 */
		private void honorSelfClosing(final boolean honor) {
			final HTMLScanner scanner = this.getDocumentScanner();
			scanner.setFeature(HTMLScanner.ALLOW_SELFCLOSING_SCRIPT, honor);
			scanner.setFeature(HTMLScanner.ALLOW_SELFCLOSING_IFRAME, honor);
		}

		protected void reset() throws XMLConfigurationException {
			for (HTMLComponent component : this.getHtmlComponents()) {
				component.reset(this);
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
					if (filter instanceof TagBalancer balancer) {
						balancer.setSvgListener(((BalancerScanner) this.getDocumentScanner())::setSvgOpen);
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


