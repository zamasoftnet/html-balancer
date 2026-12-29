package net.zamasoft.balancer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.zamasoft.balancer.ElementProps.ElementProp;

import org.htmlunit.cyberneko.xerces.util.XMLAttributesImpl;
import org.htmlunit.cyberneko.xerces.xni.Augmentations;
import org.htmlunit.cyberneko.xerces.xni.NamespaceContext;
import org.htmlunit.cyberneko.xerces.xni.QName;
import org.htmlunit.cyberneko.xerces.xni.XMLAttributes;
import org.htmlunit.cyberneko.xerces.xni.XMLDocumentHandler;
import org.htmlunit.cyberneko.xerces.xni.XMLLocator;
import org.htmlunit.cyberneko.xerces.xni.XMLString;
import org.htmlunit.cyberneko.xerces.xni.XNIException;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLConfigurationException;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentFilter;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLDocumentSource;
import org.htmlunit.cyberneko.xerces.xni.parser.XMLParserConfiguration;
import org.htmlunit.cyberneko.HTMLComponent;
import org.htmlunit.cyberneko.HTMLElements;
import org.htmlunit.cyberneko.filters.DefaultFilter;
import org.htmlunit.cyberneko.filters.NamespaceBinder;

/**
 * Balances tags in an HTML document. This component receives document events
 * and tries to correct many common mistakes that human (and computer) HTML
 * document authors make. This tag balancer can:
 * <ul>
 * <li>add missing parent elements;
 * <li>automatically close elements with optional end tags; and
 * <li>handle mis-matched inline element tags.
 * </ul>
 * <p>
 * This component recognizes the following features:
 * <ul>
 * <li>http://cyberneko.org/html/features/augmentations
 * <li>http://cyberneko.org/html/features/report-errors
 * <li>http://cyberneko.org/html/features/balance-tags/document-fragment
 * <li>http://cyberneko.org/html/features/balance-tags/ignore-outside-content
 * </ul>
 * <p>
 * This component recognizes the following properties:
 * <ul>
 * <li>http://cyberneko.org/html/properties/names/elems
 * <li>http://cyberneko.org/html/properties/names/attrs
 * <li>http://cyberneko.org/html/properties/error-reporter
 * </ul>
 * 
 * @see HTMLElements
 * 
 * @author Andy Clark
 * @author Marc Guillemot
 * @author Tatsuhiko Miyabe
 * 
 * @version $Id: TagBalancer.java 1539 2018-01-20 06:37:23Z miyabe $
 */
public class TagBalancer implements XMLDocumentFilter, HTMLComponent {
	//
	// Constants
	//

	// features

	/** Namespaces. */
	protected static final String NAMESPACES = "http://xml.org/sax/features/namespaces";

	/** Document fragment balancing only. */
	protected static final String DOCUMENT_FRAGMENT = "http://cyberneko.org/html/features/balance-tags/document-fragment";

	/** Recognized features. */
	private static final String[] RECOGNIZED_FEATURES = { NAMESPACES, DOCUMENT_FRAGMENT, };

	/** Recognized features defaults. */
	private static final Boolean[] RECOGNIZED_FEATURES_DEFAULTS = { null, Boolean.FALSE };

	// properties

	/** Modify HTML element names: { "upper", "lower", "default" }. */
	protected static final String NAMES_ELEMS = "http://cyberneko.org/html/properties/names/elems";

	/** Modify HTML attribute names: { "upper", "lower", "default" }. */
	protected static final String NAMES_ATTRS = "http://cyberneko.org/html/properties/names/attrs";

	/** Recognized properties. */
	private static final String[] RECOGNIZED_PROPERTIES = { NAMES_ELEMS, NAMES_ATTRS };

	/** Recognized properties defaults. */
	private static final Object[] RECOGNIZED_PROPERTIES_DEFAULTS = { null, null, };

	// modify HTML names

	/** Don't modify HTML names. */
	protected static final short NAMES_NO_CHANGE = 0;

	/** Match HTML element names. */
	protected static final short NAMES_MATCH = 0;

	/** Uppercase HTML names. */
	protected static final short NAMES_UPPERCASE = 1;

	/** Lowercase HTML names. */
	protected static final short NAMES_LOWERCASE = 2;

	//
	// Data
	//

	// features

	/** Namespaces. */
	protected boolean fNamespaces;

	/** Document fragment balancing only. */
	protected boolean fDocumentFragment;

	// properties

	private final XMLAttributes fEmptyAttrs = new XMLAttributesImpl();

	/** Modify HTML element names. */
	protected short fNamesElems;

	/** Modify HTML attribute names. */
	protected short fNamesAttrs;

	protected ElementProps fElementProps;

	// connections

	/** The document source. */
	protected XMLDocumentSource fDocumentSource;

	/** The document handler. */
	protected DefaultFilter fDocumentHandler = new DefaultFilter();

	// state

	/** The element stack. */
	protected final InfoStack fElementStack = new InfoStack();

	/** True if seen anything. Important for xml declaration. */
	protected boolean fSeenAnything;

	/**
	 * Formatting elements a block end tag closed, reopened before the next content rather than at once, as the HTML
	 * Standard's "reconstruct the active formatting elements" does (2026-12-08, real-site round 22, woodgears.ca:
	 * {@code <div class=col3><a href=x><img>text</div>} and the next {@code <div class=col3><a href=y>}. Reopened at
	 * once, the a took in the next div, and the next a, which closes an open a, closed that div too: its picture and
	 * caption went out of their card). Whitespace and the start of a block do not reopen them (whitespace does in the
	 * HTML Standard; nothing of it is seen), the start tag of an element that would close one drops it, as the adoption
	 * agency algorithm takes an a out of the list, and anything else reopens them first, as before.
	 */
	private List<Info> pendingFormatting;

	/**
	 * The {@link #pendingFormatting} of each open template and table: what waits before one waits until after it, and
	 * what it leaves waiting inside is dropped at its end (codex review, 2026-12-20: dropping both hid nothing, but showed
	 * the text after a template that Chrome puts back in a hidden b; 2026-12-27: the {@code <b hidden>} that a table's start
	 * closes with its paragraph came back round the table and hid it).
	 */
	private final List<FormattingMark> formattingMarks = new ArrayList<FormattingMark>();

	/** The {@link #pendingFormatting} a template or a table set aside, with its index in the stack. */
	private record FormattingMark(int index, List<Info> pending) {
	}

	private static boolean setsFormattingAside(final short code) {
		return code == HTMLElements.TEMPLATE || code == HTMLElements.TABLE;
	}

	/**
	 * The starts that leave {@link #pendingFormatting} for what comes after them (the HTML Standard does not reconstruct for
	 * them).
	 */
	private static final java.util.Set<String> DEFERRING_BLOCKS = java.util.Set.of("address", "article", "aside",
			"blockquote", "center", "dd", "details", "dialog", "div", "dl", "dt", "fieldset", "figcaption",
			"figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "li", "listing", "main",
			"menu", "nav", "ol", "p", "pre", "search", "section", "summary", "table", "template", "ul");

	/** True if the document type declaration has been seen. */
	protected boolean fSeenDoctype;

	/** True if root element has been seen. */
	protected boolean fSeenRootElement;

	/** True if the &lt;head&gt; element has been seen. */
	protected boolean fSeenHeadElement;

	/** True if the &lt;body&gt; element has been seen. */
	protected boolean fSeenBodyElement;

	/**
	 * Quirks mode, as the HTML Standard derives it from the doctype (none, or a legacy one it lists). Only there does
	 * a table start tag leave an open p open (2026-10-09).
	 */
	private boolean fQuirks;

	/**
	 * The HTML Standard's form element pointer: the last form started, until a form end tag clears it (2026-10-09).
	 * A form start tag is ignored while it is set, even after the form was closed by other end tags.
	 */
	private Info fFormPointer;

	// temp vars

	private XNIRecorder fRecorder = new XNIRecorder();

	/**
	 * On mdw.ac.at (2026-12-19) a p in a head noscript opened the body before its class was known.
	 * Defer the implicit start until the body token supplies its attributes. An implicit body has
	 * no attributes, so every attribute on that token is missing. Replay the input through the
	 * balancer after the earlier output in fRecorder: the handler can switch nesting rules at body.
	 */
	private PendingBody pendingBody;

	/** The stack keeps head until body starts, even after an explicit end tag (2026-12-20). */
	private boolean headEnded;

	private static final class PendingBody extends XNIRecorder {
		// Budget in UTF-16 code units, including a fixed charge for each event and attribute.
		static final int EVENT_COST = 256;
		static final int ATTRIBUTE_COST = 64;
		long remaining = 1024 * 1024;
		int textRemaining = 256;
		boolean inMetadata;
		/** Pause between head noscripts so later metadata reaches the head before body starts (2026-12-20). */
		boolean paused;
		int noscriptDepth;
		int svgDepth;
		int mathDepth;
		int templateDepth;
		/** A style or title that went to the head is open: its text and its end tag go there too (2026-12-25). */
		boolean inHeadMetadata;

		PendingBody() {
			this.mark();
		}

		long startSize(final QName element, final XMLAttributes attrs) {
			long size = element.getRawname().length();
			if (attrs != null) {
				for (int i = 0; i < attrs.getLength(); ++i) {
					size += ATTRIBUTE_COST;
					size += attrs.getName(i).getRawname().length();
					final String value = attrs.getValue(i);
					final String original = attrs.getNonNormalizedValue(i);
					size += value == null ? 0 : value.length();
					size += original == null || original == value ? 0 : original.length();
				}
			}
			return size;
		}

		// Count non-whitespace characters independently of how the scanner splits the text.
		boolean fitsText(final XMLString text) {
			if (!this.inMetadata && this.svgDepth == 0) {
				for (int i = 0; i < text.length(); ++i) {
					if (!Character.isWhitespace(text.charAt(i)) && --this.textRemaining < 0) {
						return false;
					}
				}
			}
			return true;
		}
	}

	private void startImplicitBody() {
		this.startElement(this.createQName("body"), null, null);
	}

	/** Share one ordered prefix and one budget across all head noscripts and the implicit body (2026-12-20). */
	private void beginPendingBody(final boolean inNoscript) {
		if (this.pendingBody == null) {
			this.pendingBody = new PendingBody();
		}
		this.pendingBody.paused = false;
		this.pendingBody.noscriptDepth = inNoscript ? 1 : 0;
	}

	private boolean holdingBody() {
		return this.pendingBody != null && !this.pendingBody.paused && !this.pendingBody.inHeadMetadata;
	}

	/**
	 * Metadata after a stray element in the head still goes to the head while the body waits: it concerns the whole
	 * document wherever it is written (2026-12-25, copper4 round 116, tireguru.net: a p opened the body before the style
	 * sheets, and the custom properties of :root came too late for the root). In a template it does nothing, and an svg
	 * has a style and a title of its own.
	 */
	private boolean isHeadMetadata(final ElementProp prop) {
		if (this.pendingBody.svgDepth > 0 || this.pendingBody.templateDepth > 0) {
			return false;
		}
		return switch (prop.code) {
		case HTMLElements.STYLE, HTMLElements.LINK, HTMLElements.META, HTMLElements.BASE, HTMLElements.TITLE -> true;
		default -> false;
		};
	}

	/** On overflow replay the prefix first, then let the caller process the current event normally. */
	private boolean holdBodyEvent(final long size) {
		if (!this.holdingBody()) {
			return false;
		}
		this.pendingBody.remaining -= PendingBody.EVENT_COST + size;
		if (this.pendingBody.remaining >= 0) {
			return true;
		}
		this.startImplicitBody();
		return false;
	}

	private void holdBodyStart(final ElementProp prop, final QName element, final XMLAttributes attrs,
			final Augmentations augs, final boolean selfClosing) {
		// Tell the scanner about SVG before replay (2026-12-20, bidster.net). Until 2026-12-29 an svg outside a noscript
		// started the body at once, and the page lost the class and the id of its body tag (copper4 round 149,
		// aegpresents.com: a sheet of icons in the head).
		final boolean svg = "svg".equalsIgnoreCase(element.getLocalpart());
		if (this.holdBodyEvent(this.pendingBody.startSize(element, attrs))) {
			if (prop.code == HTMLElements.NOSCRIPT && this.pendingBody.noscriptDepth > 0) {
				++this.pendingBody.noscriptDepth;
			}
			if (prop.code == HTMLElements.TEMPLATE) {
				++this.pendingBody.templateDepth;
			}
			if (!selfClosing && "math".equalsIgnoreCase(element.getLocalpart())) {
				++this.pendingBody.mathDepth;
			}
			if (svg && !selfClosing) {
				if (++this.pendingBody.svgDepth == 1 && this.fElementStack.svgListener != null) {
					this.fElementStack.svgListener.accept(Boolean.TRUE);
				}
			}
			this.pendingBody.inMetadata = prop.code == HTMLElements.STYLE || prop.code == HTMLElements.SCRIPT
					|| prop.code == HTMLElements.TITLE;
			// A buffered math is not on the stack yet. Keep the slash until replay, except where the scanner
			// needs an answer now (2026-12-20, copper4 round 92, spectrio.com).
			if (selfClosing && !this.readAsText(prop.code)) {
				this.pendingBody.emptyElement(element, attrs, augs);
			} else {
				this.pendingBody.startElement(element, attrs, augs);
			}
			return;
		}
		this.startElement(element, attrs, augs);
	}

	private boolean holdBodyEnd(final QName element, final Augmentations augs) {
		final PendingBody pending = this.pendingBody;
		final short code = this.getElementProp(element).code;
		if (pending.mathDepth > 0 && "math".equalsIgnoreCase(element.getLocalpart())) {
			--pending.mathDepth;
		}
		if (pending.svgDepth > 0 && "svg".equalsIgnoreCase(element.getLocalpart())) {
			if (--pending.svgDepth == 0 && this.fElementStack.svgListener != null) {
				this.fElementStack.svgListener.accept(Boolean.FALSE);
			}
		}
		if (code == HTMLElements.TEMPLATE && pending.templateDepth > 0) {
			--pending.templateDepth;
		}
		pending.inMetadata = false;
		if (code == HTMLElements.HEAD) {
			pending.noscriptDepth = 0;
			return true;
		}
		if (code == HTMLElements.NOSCRIPT && pending.noscriptDepth > 0 && --pending.noscriptDepth == 0) {
			// Close only the head wrapper. Replay its fallback through the normal body rules (2026-12-20).
			pending.paused = true;
			if (pending.svgDepth > 0 && this.fElementStack.svgListener != null) {
				this.fElementStack.svgListener.accept(Boolean.FALSE);
			}
			pending.svgDepth = pending.mathDepth = 0;
			return false;
		}
		pending.endElement(element, augs);
		return true;
	}

	// CDATA tests the node itself, even at a foreign node whose children are HTML (2026-12-27).
	boolean inForeignContent() {
		if (this.holdingBody()) {
			return this.isForeignContentPending();
		}
		final InfoStack stack = this.fElementStack;
		return stack.top > 0 && (stack.peek().content != Info.Content.HTML
				|| stack.top > 1 && stack.data[stack.top - 2].content != Info.Content.HTML);
	}

	/** Whether an open svg or math waits for the body tag. */
	boolean isForeignContentPending() {
		return this.holdingBody() && (this.pendingBody.svgDepth > 0 || this.pendingBody.mathDepth > 0);
	}

	public TagBalancer() {
		this.fElementProps = ElementProps.getElementProps("legacy.xml");
	}

	public void setElementProps(ElementProps props) {
		this.fElementProps = props;
	}

	public ElementProps getElementProps() {
		return this.fElementProps;
	}

	/**
	 * Tells {@code listener} true when an svg element opens and false when the last open one closes (2026-11-25, see
	 * {@link SAXParser}).
	 */
	void setSvgListener(final java.util.function.Consumer<Boolean> listener) {
		this.fElementStack.svgListener = listener;
	}

	/** Told true when the scanner is to read what follows a self-closing element as markup, or null. */
	private java.util.function.Consumer<Boolean> selfClosingListener;

	/** Whether {@link #selfClosingListener} was last told true. */
	private boolean selfClosingHonored;

	/**
	 * Tells {@code listener} true after a self-closing script, iframe or style of an svg, when neko's scanner is to read
	 * what follows as markup, and false at the next start tag (2026-12-07, see {@link #emptyElement} and {@link SAXParser}).
	 */
	void setSelfClosingListener(final java.util.function.Consumer<Boolean> listener) {
		this.selfClosingListener = listener;
	}

	//
	// HTMLComponent methods
	//

	/** Returns the default state for a feature. */
	public Boolean getFeatureDefault(String featureId) {
		int length = RECOGNIZED_FEATURES != null ? RECOGNIZED_FEATURES.length : 0;
		for (int i = 0; i < length; i++) {
			if (RECOGNIZED_FEATURES[i].equals(featureId)) {
				return RECOGNIZED_FEATURES_DEFAULTS[i];
			}
		}
		return null;
	} // getFeatureDefault(String):Boolean

	/** Returns the default state for a property. */
	public Object getPropertyDefault(String propertyId) {
		int length = RECOGNIZED_PROPERTIES != null ? RECOGNIZED_PROPERTIES.length : 0;
		for (int i = 0; i < length; i++) {
			if (RECOGNIZED_PROPERTIES[i].equals(propertyId)) {
				return RECOGNIZED_PROPERTIES_DEFAULTS[i];
			}
		}
		return null;
	} // getPropertyDefault(String):Object

	//
	// XMLComponent methods
	//

	/** Returns recognized features. */
	public String[] getRecognizedFeatures() {
		return RECOGNIZED_FEATURES;
	} // getRecognizedFeatures():String[]

	/** Returns recognized properties. */
	public String[] getRecognizedProperties() {
		return RECOGNIZED_PROPERTIES;
	} // getRecognizedProperties():String[]

	/** Resets the component. */
	public void reset(XMLParserConfiguration manager) throws XMLConfigurationException {
		// get features
		this.fNamespaces = manager.getFeature(NAMESPACES);
		this.fDocumentFragment = manager.getFeature(DOCUMENT_FRAGMENT);

		// get properties
		this.fNamesElems = getNamesValue(String.valueOf(manager.getProperty(NAMES_ELEMS)));
		this.fNamesAttrs = getNamesValue(String.valueOf(manager.getProperty(NAMES_ATTRS)));
	} // reset(XMLParserConfiguration)

	/** Sets a feature. */
	public void setFeature(String featureId, boolean state) throws XMLConfigurationException {

	} // setFeature(String,boolean)

	/** Sets a property. */
	public void setProperty(String propertyId, Object value) throws XMLConfigurationException {

		if (propertyId.equals(NAMES_ELEMS)) {
			this.fNamesElems = getNamesValue(String.valueOf(value));
			return;
		}

		if (propertyId.equals(NAMES_ATTRS)) {
			this.fNamesAttrs = getNamesValue(String.valueOf(value));
			return;
		}

	} // setProperty(String,Object)

	//
	// XMLDocumentSource methods
	//

	/** Sets the document handler. */
	public void setDocumentHandler(XMLDocumentHandler handler) {
		final RecoderFilter filter = new RecoderFilter();
		filter.setDocumentHandler(handler);
		this.fDocumentHandler = filter;
	} // setDocumentHandler(XMLDocumentHandler)

	// @since Xerces 2.1.0

	/** Returns the document handler. */
	public XMLDocumentHandler getDocumentHandler() {
		return this.fDocumentHandler.getDocumentHandler();
	} // getDocumentHandler():XMLDocumentHandler

	//
	// XMLDocumentHandler methods
	//

	// since Xerces-J 2.2.0

	/** Start document. */
	public void startDocument(XMLLocator locator, String encoding, NamespaceContext nscontext, Augmentations augs)
			throws XNIException {
		// reset state
		this.fElementStack.clear();
		this.fSeenAnything = false;
		this.pendingFormatting = null;
		this.formattingMarks.clear();
		this.pendingBody = null;
		this.headEnded = false;
		this.fSeenDoctype = false;
		this.fSeenRootElement = false;
		this.fSeenHeadElement = false;
		this.fSeenBodyElement = false;
		this.fQuirks = true;
		this.fFormPointer = null;
		// What a document that ended before its body left in the recorder is not this document's (2026-12-24)
		this.fRecorder.reset();
		if (!this.fDocumentFragment) {
			this.fRecorder.mark();
		}

		// pass on event
		this.fDocumentHandler.startDocument(locator, encoding, nscontext, augs);

	} // startDocument(XMLLocator,String,Augmentations)

	// old methods

	/** XML declaration. */
	public void xmlDecl(String version, String encoding, String standalone, Augmentations augs) throws XNIException {
		this.fDocumentHandler.getDocumentHandler().xmlDecl(version, encoding, standalone, augs);
	} // xmlDecl(String,String,String,Augmentations)

	/** Doctype declaration. */
	public void doctypeDecl(String rootElementName, String publicId, String systemId, Augmentations augs)
			throws XNIException {
		this.fSeenAnything = true;
		if (!this.fSeenRootElement && !this.fSeenDoctype) {
			this.fSeenDoctype = true;
			this.fQuirks = isQuirksDoctype(rootElementName, publicId, systemId);
			this.fDocumentHandler.getDocumentHandler().doctypeDecl(rootElementName, publicId, systemId, augs);
		}
	} // doctypeDecl(String,String,String,Augmentations)

	/** End document. */
	public void endDocument(Augmentations augs) throws XNIException {
		// Supply a body for an empty document or replay a pending body with no explicit start tag.
		if (!this.fSeenBodyElement && !this.fDocumentFragment) {
			this.startImplicitBody();
		}
		this.pendingFormatting = null;

		// pop all remaining elements
		int length = this.fElementStack.top;
		for (int i = 0; i < length; i++) {
			final Info info = this.fElementStack.pop();
			this.callEndElement(info.qname, null);
		}

		// call handler
		this.fDocumentHandler.getDocumentHandler().endDocument(augs);
	} // endDocument(Augmentations)

	/** Comment. */
	public void comment(XMLString text, Augmentations augs) throws XNIException {
		this.lineFeedIsNotFirst();
		if (this.pendingBody != null && this.holdBodyEvent(text.length())) {
			this.pendingBody.comment(text, augs);
			return;
		}
		this.fSeenAnything = true;
		if (!this.fSeenBodyElement) {
			this.fDocumentHandler.getDocumentHandler().comment(text, augs);
			return;
		}
		this.fDocumentHandler.comment(text, augs);
	} // comment(XMLString,Augmentations)

	/**
	 * Something other than text follows the start tag of the open element: a line feed after it is no longer the
	 * first thing in a textarea, pre or listing, and stays ({@code Info.dropsLineFeed}; the HTML Standard ignores a
	 * line feed only as the next token after the start tag).
	 */
	private void lineFeedIsNotFirst() {
		if (this.fElementStack.top >= 1) {
			this.fElementStack.peek().dropsLineFeed = false;
		}
	}

	/** Processing instruction. */
	public void processingInstruction(String target, XMLString data, Augmentations augs) throws XNIException {
		this.lineFeedIsNotFirst();
		if (this.pendingBody != null
				&& this.holdBodyEvent((long) target.length() + (data == null ? 0 : data.length()))) {
			this.pendingBody.processingInstruction(target, data, augs);
			return;
		}
		this.fSeenAnything = true;
		if (!this.fSeenBodyElement) {
			this.fDocumentHandler.getDocumentHandler().processingInstruction(target, data, augs);
			return;
		}

		this.fDocumentHandler.processingInstruction(target, data, augs);
	} // processingInstruction(String,XMLString,Augmentations)

	/**
	 * Whether the innermost open element is a head element that holds elements, such as a noscript in the head
	 * (2026-11-30). An empty element in it (the pixel image of a tracker) stays there, in the head: it opened the body,
	 * and the body start tag after the head was dropped with its attributes. So does an iframe (2026-12-09, COPPER's
	 * real-site round 30, tkfd.or.jp: the iframe of Google Tag Manager opened the body, and the style sheets after it
	 * came too late for the root; the navy of the header, a custom property of :root, was lost).
	 */
	private boolean inHeadContainer() {
		if (this.fElementStack.top < 1 || !this.inHead()) {
			return false;
		}
		final ElementProps.ElementProp parent = this.fElementStack.peek().prop;
		return parent.is(ElementProps.FLAG_HEAD) && !parent.is(ElementProps.FLAG_EMPTY);
	}

	/**
	 * On bidster.net (2026-12-20) a div in a head noscript moved later style sheets into the body.
	 * Defer visible fallback content until those sheets have been processed and the body starts.
	 */
	private boolean inHeadNoscript() {
		return !this.fSeenBodyElement && !this.fDocumentFragment && this.fElementStack.top > 0
				&& this.fElementStack.peek().prop.code == HTMLElements.NOSCRIPT && this.inHead() && !this.inHeadTemplate();
	}

	/**
	 * Whether a template in the head is open (2026-11-30). Whatever it holds stays in it, as in the HTML Standard's "in
	 * template" mode (its content is never drawn): an icon template in the head opened the body, and the style sheets
	 * after it came after the body's start and were not applied (Starlight's documentation).
	 */
	private boolean inHeadTemplate() {
		for (int i = this.fElementStack.top - 1; i >= 0; --i) {
			final short code = this.fElementStack.data[i].prop.code;
			if (code == HTMLElements.TEMPLATE) {
				return this.inHead();
			}
			if (code == HTMLElements.HEAD) {
				return false;
			}
		}
		return false;
	}

	private boolean inHead() {
		for (int i = this.fElementStack.top - 1; i >= 0; --i) {
			Info parent = this.fElementStack.data[i];
			if (parent.prop.code == HTMLElements.HEAD) {
				return true;
			}
		}
		return false;
	}

	/** Start element. */
	public void startElement(final QName element, XMLAttributes attrs, final Augmentations augs) throws XNIException {
		this.lineFeedIsNotFirst();
		this.startElement(element, attrs, augs, false);
	}

	private void startElement(final QName element, XMLAttributes attrs, final Augmentations augs,
			final boolean selfClosing) throws XNIException {
		if (this.selfClosingHonored) {
			// a script or an iframe after this one is read as text again (see emptyElement)
			this.selfClosingHonored = false;
			this.selfClosingListener.accept(Boolean.FALSE);
		}
		this.fSeenAnything = true;
		this.normalizeAttributes(attrs);
		if ("image".equalsIgnoreCase(element.getRawname()) && !this.fElementStack.hasSvg()
				&& !this.fElementStack.hasMath() && (this.pendingBody == null || this.pendingBody.svgDepth == 0)) {
			// HTML reads an image as an img (HTML Standard 13.2.6.4.7; 2026-12-25, copper4 round 129, highfy.pk: the
			// product photos of <image src="..."> were missing)
			element.setValues(element.getPrefix(), "img", "img", element.getUri());
		}
		final ElementProp prop = this.getElementProp(element);
		if (prop.code != HTMLElements.BODY) {
			if (!this.holdingBody() && this.inHeadNoscript()) {
				// Direct tracker pixels and iframes stay in the head even with html4.xml (2026-12-20).
				if (prop.is(ElementProps.FLAG_EMPTY) || prop.code == HTMLElements.IFRAME) {
					this.directStartElement(prop, element, attrs, augs);
					return;
				}
				if (!prop.is(ElementProps.FLAG_HEAD) || prop.code == HTMLElements.NOSCRIPT) {
					this.beginPendingBody(true);
				}
			}
			if (this.holdingBody()) {
				if (!this.isHeadMetadata(prop)) {
					this.holdBodyStart(prop, element, attrs, augs, selfClosing);
					return;
				}
				this.pendingBody.inHeadMetadata = !prop.is(ElementProps.FLAG_EMPTY);
			}
		}
		if (this.pendingFormatting != null && dropsPendingFormatting(prop.code)) {
			this.pendingFormatting = null;
		}
		if (this.pendingFormatting != null) {
			if (prop.contains(ElementProps.SET_OPEN_CLOSES)) {
				this.pendingFormatting.removeIf(info -> prop.contains(ElementProps.SET_OPEN_CLOSES, info.prop.code));
			}
			if (this.pendingFormatting.isEmpty()) {
				this.pendingFormatting = null;
			} else if (!defersFormatting(element)) {
				this.reopenPendingFormatting();
			}
		}

		if (prop.code == HTMLElements.HTML) {
			if (this.fSeenRootElement) {
				return;
			}
			this.directStartElement(prop, element, attrs, augs);
			this.fSeenRootElement = true;
			return;
		}
		if (prop.code == HTMLElements.HEAD) {
			if (this.fSeenHeadElement) {
				return;
			}
			if (!this.fSeenRootElement) {
				final QName html = this.createQName("html");
				this.directStartElement(this.getElementProp(html), html, this.emptyAttributes(), null);
				this.fSeenRootElement = true;
			}
			this.directStartElement(prop, element, attrs, augs);
			this.fSeenHeadElement = true;
			return;
		}

		if (prop.is(ElementProps.FLAG_BODY)) {
			// Start body
			if (this.fSeenBodyElement) {
				return;
			}
			if (this.fDocumentFragment) {
				this.directStartElement(prop, element, attrs, augs);
				return;
			}
			if (!this.fSeenRootElement) {
				final QName html = this.createQName("html");
				this.directStartElement(this.getElementProp(html), html, this.emptyAttributes(), null);
				this.fSeenRootElement = true;
			}
			if (!this.fSeenHeadElement) {
				XMLDocumentHandler handler = this.fDocumentHandler.getDocumentHandler();
				final QName head = this.createQName("head");
				handler.startElement(head, this.emptyAttributes(), null);
				handler.endElement(head, null);
				this.fSeenHeadElement = true;
			}
			while (this.fElementStack.peek().prop.code != HTMLElements.HTML) {
				this.directEndElement(null);
			}
			this.directStartElement(prop, element, attrs, augs);
			this.fSeenBodyElement = true;
			this.fRecorder.refeed(this.fDocumentHandler);
			if (this.pendingBody != null) {
				final PendingBody pending = this.pendingBody;
				this.pendingBody = null;
				pending.refeed(this);
			}
			return;
		}

		// Supply the missing head
		final boolean headElement = prop.code == HTMLElements.NOSCRIPT && !this.fDocumentFragment && !this.fSeenBodyElement
				? !this.headEnded : prop.is(ElementProps.FLAG_HEAD);
		if (!this.fDocumentFragment && !this.fSeenBodyElement && !headElement
				&& (this.fSeenHeadElement || !isBrokenRoot(prop, element))
				&& !((prop.is(ElementProps.FLAG_EMPTY) || prop.code == HTMLElements.IFRAME) && this.inHeadContainer())
				&& !this.inHeadTemplate()) {
			// Starting a non-head element implicitly opens body (the HTML Standard transition
			// from "before head"/"in head" to "in body").
			// Once head is established, move all elements, including unknown ones, into body as before
			// (renders custom tags in head as body text; covered by 1100-HEAD/unknown).
			// Only before head, do not trigger this for a malformed root (see isBrokenRoot).
			// Previously, this completion only applied to documents where head had been seen. In fragments
			// without body, elements flowed unwrapped outside html/body, and downstream synthesis injected
			// html/head/body inside open elements, corrupting the entire tree (observed in e-Gov legislation
			// HTML: styles shifted by one element; all ancestors remained open, breaking streaming
			// and causing OOM. 2026-08-09).
			if (this.inHead()) {
				this.beginPendingBody(false);
				this.holdBodyStart(prop, element, attrs, augs, selfClosing);
				return;
			}
			this.startImplicitBody();
		} else if (!this.fSeenHeadElement && headElement) {
			final QName head = this.createQName("head");
			this.startElement(head, this.emptyAttributes(), null);
		}

		// Check the parent element
		if (this.fElementStack.top >= 1) {
			{
				Info parent = this.fElementStack.peek();
				if (!this.fSeenBodyElement && (this.inHead() || parent.prop.is(ElementProps.FLAG_HEAD))) {
					this.directStartElement(prop, element, attrs, augs);
					return;
				}
			}
			this.leaveForeignContent(element, attrs);
			this.closeRemovedForms();
			if (prop.code == HTMLElements.FORM && this.fFormPointer != null) {
				// "in body": a form start tag is ignored while the form element pointer is set, also when that
				// form was closed by an end tag other than </form> (lwn.net: its login form went into the comment
				// form left open in an earlier copy of the page, so Chrome has no form around the fields).
				return;
			}
			if (prop.contains(ElementProps.SET_OPEN_CLOSES, HTMLElements.P)
					|| prop.code == HTMLElements.TABLE && !this.fQuirks
					|| "search".equalsIgnoreCase(element.getRawname())
					|| "hgroup".equalsIgnoreCase(element.getRawname())) {
				// Outside quirks mode a table closes an open p ("close a p element"; w3c.org/Style/Examples). A search and an
				// hgroup element have no rule of their own in legacy.xml.
				this.closeParagraphInButtonScope();
			}

			if (prop.contains(ElementProps.SET_DIGS_FOR)) {
				// Unwind the ancestor stack until the required parent is reached
				int close = 0;
				for (int i = this.fElementStack.top - 1; i >= 0; --i) {
					final Info info = this.fElementStack.data[i];
					if (info.prop.code == HTMLElements.HTML || info.prop.code == HTMLElements.HEAD) {
						// Do not close the HTML tag until DocumentEnd
						// Do not close the HEAD tag until content starts
						break;
					}
					if (prop.contains(ElementProps.SET_DIGS_FOR, info.prop.code)) {
						close = this.fElementStack.top - i - 1;
						break;
					}
				}
				for (int i = 0; i < close; ++i) {
					final Info info = this.fElementStack.pop();
					this.callEndElement(info.qname, null);
				}
			}

			if (prop.contains(ElementProps.SET_OPEN_CLOSES)) {
				// Close the specified parent
				int close = 0;
				for (int i = this.fElementStack.top - 1; i >= 0; --i) {
					final Info info = this.fElementStack.data[i];
					if (info.prop.code == HTMLElements.HTML || info.prop.code == HTMLElements.HEAD) {
						// Do not close the HTML tag until DocumentEnd
						// Do not close the HEAD tag until content starts
						break;
					}
					if (prop.contains(ElementProps.SET_OPEN_CLOSES, info.prop.code) && info.prop.code != HTMLElements.P
							// A heading closes another one only when it is the current node: <h2><a><h3> nests
							&& (!isHeading(prop.code) || !isHeading(info.prop.code)
									|| i == this.fElementStack.top - close - 1)) {
						close = this.fElementStack.top - i;
					}
					// The search of an li, a dt or a dd for the one it closes ends at a special element other than address, div
					// and p (HTML Standard, "in body"): <li><section><li> nests
					if ((prop.code == HTMLElements.LI || prop.code == HTMLElements.DT || prop.code == HTMLElements.DD)
							&& info.prop.code != HTMLElements.ADDRESS && info.prop.code != HTMLElements.DIV
							&& info.prop.code != HTMLElements.P && this.isSpecial(info, i)) {
						break;
					}
					// The adoption agency algorithm moves blocks out of the old a or nobr. We cannot move events
					// already sent, so nest the new element instead of closing those blocks (2026-12-19,
					// propakistani.pk: the author's social links closed two divs and pushed the share count out).
					if ((prop.code == HTMLElements.A || prop.code == HTMLElements.NOBR) && !isPhrasingContent(info)) {
						break;
					}
					if (prop.contains(ElementProps.SET_STOP_CLOSE_BY)
							&& prop.contains(ElementProps.SET_STOP_CLOSE_BY, info.prop.code)) {
						// Stop searching
						break;
					}
					if (prop.contains(ElementProps.SET_DIGS_FOR)
							&& prop.contains(ElementProps.SET_DIGS_FOR, info.prop.code)) {
						// Stop searching
						break;
					}
				}
				this.closeForStart(close, prop);
			}
		}
		if (this.pendingFormatting != null && !defersFormatting(element)) {
			// What the start tag has closed on its way comes back round it
			this.reopenPendingFormatting();
		}
		if (this.fElementStack.top >= 1) {
			{
				Info parent = this.fElementStack.peek();
				// Ignore the start tag directly inside the parent element
				if (parent.prop.contains(ElementProps.SET_DISCARDS_OPEN)
						&& parent.prop.contains(ElementProps.SET_DISCARDS_OPEN, prop.code)) {
					return;
				}
			}

			{
				final Info parent = this.fElementStack.peek();
				// Insert the required parent
				if (prop.contains(ElementProps.SET_INSERT_PARENTS)) {
					if (!prop.contains(ElementProps.SET_INSERT_PARENTS, parent.prop.code)) {
						String parentName = ElementProps.getHTMLElementName(prop.tags[ElementProps.SET_INSERT_PARENTS][0]);
						final QName parentTag = this.createQName(parentName);
						this.startElement(parentTag, this.emptyAttributes(), null);
					}
				}
			}
		}

		// Close and reopen
		List<Info> continueTags = null;
		if (prop.contains(ElementProps.SET_OPEN_SPLITS)) {
			while (this.fElementStack.top >= 1) {
				Info info = this.fElementStack.peek();
				if (!prop.contains(ElementProps.SET_OPEN_SPLITS, info.prop.code)) {
					break;
				}
				info = this.fElementStack.pop();
				this.callEndElement(info.qname, null);
				if (continueTags == null) {
					continueTags = new ArrayList<Info>();
				}
				continueTags.add(info);
			}
		}

		// call handler
		if (prop.is(ElementProps.FLAG_EMPTY)) {
			if (attrs == null) {
				attrs = this.emptyAttributes();
			}
			this.fDocumentHandler.emptyElement(element, attrs, augs);
		} else {
			final Info info = new Info(prop, element, attrs);
			info.dropsLineFeed = prop.code == HTMLElements.TEXTAREA || prop.code == HTMLElements.PRE
					|| prop.code == HTMLElements.LISTING;
			if (setsFormattingAside(prop.code)) {
				this.formattingMarks.add(new FormattingMark(this.fElementStack.top, this.pendingFormatting));
				this.pendingFormatting = null;
			}
			this.fElementStack.push(info);
			if (prop.code == HTMLElements.FORM) {
				this.fFormPointer = info;
			}
			if (attrs == null) {
				attrs = this.emptyAttributes();
			}
			this.fDocumentHandler.getDocumentHandler().startElement(element, attrs, augs);
		}

		if (continueTags != null) {
			for (int i = continueTags.size() - 1; i >= 0; --i) {
				Info info = (Info) continueTags.get(i);
				this.startElement(info.qname, info.atts, null);
			}
		}
	}// startElement(QName,XMLAttributes,Augmentations)

	/**
	 * Whether an element is a root start tag written wrong ({@code <html">}). Opening body for it would make the style, link
	 * and title elements after it bypass the head and lose their styles (copper4's 0120-flow/012-margin). Until 2026-12-24
	 * every unknown element was taken for one, so {@code <html><my-app>text</my-app>} opened body inside {@code my-app}, and
	 * {@code </my-app>} came before the end of body.
	 */
	private static boolean isBrokenRoot(final ElementProp prop, final QName element) {
		return prop.code == HTMLElements.UNKNOWN && element.getRawname().regionMatches(true, 0, "html", 0, 4);
	}

	private QName createQName(String tagName) {
		tagName = modifyName(tagName, this.fNamesElems);
		return new QName(null, tagName, tagName, null);
	}

	/**
	 * Ignore the self-closing flag on non-void HTML elements, including unknown ones, and let the usual rules close
	 * them (2026-12-20, copper4 round 92, spectrio.com). Closing {@code <section id="wifiHero" class="page-hero" />}
	 * here left its purple background empty and the white title on white. A table has stayed open since 2026-12-09
	 * (copper4's real-site round 24, mineral data sheets): closing {@code <table width="95%"/>} inside a header cell
	 * sent the rows to the outer table and pushed their values off the paper.
	 *
	 * <p>
	 * Keep the scanner handling for elements read up to their end tag as text (2026-12-07). The scanner used to
	 * keep reading text after the element was closed here. Without an end tag the rest of the page was printed
	 * after the element: on Brevo's pricing page a tag manager's {@code <iframe .../>} in the head printed
	 * the page's markup on 34 pages, and a
	 * {@code <script src="..."/>} printed the next script. A script and an iframe end here as before, and the scanner
	 * is told to read what follows as markup ({@link #setSelfClosingListener}); the others stay open, as in browsers, and
	 * the text up to their end tag is their content. In an svg or math element every self-closing tag ends its element
	 * (2026-12-29: drawing programs write {@code <defs><style/></defs>}, and the rest of the page was the style sheet).
	 * </p>
	 */
	public void emptyElement(final QName elem, XMLAttributes attrs, Augmentations augs) throws XNIException {
		this.lineFeedIsNotFirst();
		this.startElement(elem, attrs, augs, true);
		final ElementProp prop = this.getElementProp(elem);
		if (prop.is(ElementProps.FLAG_EMPTY)) {
			return;
		}
		final boolean honor;
		if (this.readAsText(prop.code)) {
			honor = this.selfClosingListener != null && (prop.code == HTMLElements.SCRIPT
					|| prop.code == HTMLElements.IFRAME || this.inForeignContent());
			if (!honor) {
				return;
			}
		} else {
			if (this.holdingBody()) {
				return;
			}
			// Count the root itself: startElement has already pushed a self-closing svg or math
			// (2026-12-20, copper4 round 92, spectrio.com).
			if (!this.fElementStack.hasSvg() && !this.fElementStack.hasMath()
					&& !this.hasFallbackContent(elem, prop)) {
				return;
			}
			honor = false;
		}
		this.endElement(elem, augs);
		if (honor) {
			this.selfClosingHonored = true;
			this.selfClosingListener.accept(Boolean.TRUE);
		}
	} // emptyElement(QName,XMLAttributes,Augmentations)

	/**
	 * Close these elements to keep the content that follows visible: browsers take it as fallback content
	 * (2026-12-20, copper4 round 92, spectrio.com). In legacy.xml video, audio and canvas share the UNKNOWN
	 * properties, so use neko's own code for them.
	 */
	private boolean hasFallbackContent(final QName elem, final ElementProp prop) {
		return switch (prop.code == HTMLElements.UNKNOWN ? this.getElementCode(elem) : prop.code) {
		case HTMLElements.VIDEO, HTMLElements.AUDIO, HTMLElements.CANVAS, HTMLElements.OBJECT -> true;
		default -> false;
		};
	}

	/**
	 * Whether neko's scanner reads the content of an element with this code up to its end tag as text (neko 4.21's
	 * HTMLScanner: the script scanner, iframe, noframes and noembed, and its special elements; a title only outside an
	 * svg, {@link SAXParser}). A noscript is read as markup (parse-noscript-content).
	 */
	private boolean readAsText(final short code) {
		switch (code) {
		case HTMLElements.SCRIPT:
		case HTMLElements.IFRAME:
		case HTMLElements.STYLE:
		case HTMLElements.TEXTAREA:
		case HTMLElements.XMP:
		case HTMLElements.NOFRAMES:
		case HTMLElements.NOEMBED:
		case HTMLElements.PLAINTEXT:
			return true;
		case HTMLElements.TITLE:
			return !this.fElementStack.hasSvg() && (this.pendingBody == null || this.pendingBody.svgDepth == 0);
		default:
			return false;
		}
	}

	/** Start CDATA section. */
	public void startCDATA(Augmentations augs) throws XNIException {
		this.lineFeedIsNotFirst();
		if (this.holdBodyEvent(0)) {
			this.pendingBody.startCDATA(augs);
			return;
		}
		this.fSeenAnything = true;
		if (!this.fSeenBodyElement && this.fElementStack.top >= 1) {
			Info parent = this.fElementStack.peek();
			if (parent.prop.is(ElementProps.FLAG_HEAD)) {
				this.fDocumentHandler.getDocumentHandler().startCDATA(augs);
				return;
			}
		}

		// call handler
		this.fDocumentHandler.startCDATA(augs);
	} // startCDATA(Augmentations)

	/** End CDATA section. */
	public void endCDATA(Augmentations augs) throws XNIException {
		if (this.holdBodyEvent(0)) {
			this.pendingBody.endCDATA(augs);
			return;
		}
		if (!this.fSeenBodyElement && this.fElementStack.top >= 1) {
			Info parent = this.fElementStack.peek();
			if (parent.prop.is(ElementProps.FLAG_HEAD)) {
				this.fDocumentHandler.getDocumentHandler().endCDATA(augs);
				return;
			}
		}

		// call handler
		this.fDocumentHandler.endCDATA(augs);
	} // endCDATA(Augmentations)

	/** Characters. */
	public void characters(XMLString text, final Augmentations augs) throws XNIException {
		if (!this.holdingBody() && this.inHeadNoscript() && !isWhitespace(text)) {
			this.beginPendingBody(true);
		} else if (this.pendingBody != null && this.pendingBody.paused
				&& this.fElementStack.peek().prop.code == HTMLElements.HEAD && !isWhitespace(text)) {
			// Append bare body text here because fRecorder would emit it before the prefix (2026-12-20).
			this.beginPendingBody(false);
		}
		if (this.pendingBody != null && this.holdBodyEvent(text.length())) {
			// Allow a short plugin message, but stream ordinary body text promptly.
			if (this.pendingBody.fitsText(text)) {
				this.pendingBody.characters(text, augs);
				return;
			}
			this.startImplicitBody();
		}
		if (this.fElementStack.top >= 1 && this.fElementStack.peek().dropsLineFeed) {
			this.fElementStack.peek().dropsLineFeed = false;
			if (text.length() > 0 && text.charAt(0) == '\n') {
				if (text.length() == 1) {
					return;
				}
				text = new XMLString(text.toString().substring(1));
			}
		}
		if (!this.fDocumentFragment) {
			// handle bare characters
			if (!this.fSeenAnything) {
				if (isWhitespace(text)) {
					return;
				}
			}
		}
		this.fSeenAnything = true;

		// Check the parent element
		this.closeRemovedForms();
		if (this.fElementStack.top >= 1) {
			Info parent = this.fElementStack.peek();
			// Insert the required parent
			if (parent.prop.contains(ElementProps.SET_INSERT_BY_TEXT)) {
				if (!isWhitespace(text)) {
					final String parentName = ElementProps
							.getHTMLElementName(parent.prop.tags[ElementProps.SET_INSERT_BY_TEXT][0]);
					final QName parentTag = this.createQName(parentName);
					this.startElement(parentTag, this.emptyAttributes(), null);
				}
			}
			if (parent.prop.is(ElementProps.FLAG_IGNORE_TEXT)) {
				if (!isWhitespace(text)) {
					return;
				}
			}
			if (parent.prop.is(ElementProps.FLAG_CLOSE_BY_TEXT)) {
				if (!isWhitespace(text)) {
					parent = this.fElementStack.pop();
					this.callEndElement(parent.qname, null);
				}
			}
			if (!this.fSeenBodyElement) {
				if (parent.prop.is(ElementProps.FLAG_HEAD) || this.inHeadTemplate()
						|| (parent.prop.code == HTMLElements.IFRAME && this.inHead())) {
					// The text of a template in the head stays in it too (it was moved to the body's start), and so
					// does the fallback text of an iframe kept in the head (2026-12-09, codex review)
					this.fDocumentHandler.getDocumentHandler().characters(text, augs);
					return;
				}
				if (parent.prop.code == HTMLElements.HTML || this.inHead()) {
					if (isWhitespace(text)) {
						this.fDocumentHandler.getDocumentHandler().characters(text, augs);
						return;
					}
				}
			}
		}

		if (this.pendingFormatting != null && !isWhitespace(text)) {
			this.reopenPendingFormatting();
		}

		// call handler
		this.fDocumentHandler.characters(text, augs);
	} // characters(XMLString,Augmentations)

	private static boolean defersFormatting(final QName element) {
		final String local = element.getLocalpart() == null ? element.getRawname() : element.getLocalpart();
		return local != null && DEFERRING_BLOCKS.contains(local.toLowerCase(java.util.Locale.ROOT));
	}

	/**
	 * Closes the top elements of the stack for a start tag. The formatting elements among them, but for those the start
	 * tag closes itself (the a before an a), wait for the next content as those an end tag closes do (2026-12-26:
	 * {@code <p><b>a<div>b} and {@code <li><i>a<li>b} lost the b and the i).
	 */
	private void closeForStart(final int close, final ElementProp prop) {
		List<Info> closed = null;
		for (int i = 0; i < close; ++i) {
			final Info info = this.fElementStack.pop();
			this.callEndElement(info.qname, null);
			if (isFormattingElement(info.prop.code) && !dropsPendingFormatting(prop.code)
					&& !prop.contains(ElementProps.SET_OPEN_CLOSES, info.prop.code)) {
				if (closed == null) {
					closed = new ArrayList<Info>();
				}
				closed.add(info);
			}
		}
		if (closed != null) {
			this.keepFormatting(closed);
		}
	}

	/** Lets formatting elements closed by a tag wait for the next content ({@link #pendingFormatting}), last closed first. */
	private void keepFormatting(final List<Info> closed) {
		// An a without href is a link target: it does not come back. Chrome reopens it at the next character,
		// whitespace included, around the blocks after it; waiting for text put it inside them instead, where
		// ".c-body a { color: ... }" turned the rest of the document into link color (2026-12-08, round 22's
		// A/B, ipsj.or.jp: an unclosed <a name="1">)
		closed.removeIf(info -> info.prop.code == HTMLElements.A && info.atts != null && info.atts.getValue("href") == null);
		if (closed.isEmpty()) {
			return;
		}
		// Those still waiting were closed inside these: they come back inside them (reopened last first)
		if (this.pendingFormatting != null) {
			this.pendingFormatting.addAll(closed);
		} else {
			this.pendingFormatting = closed;
		}
		// The HTML Standard keeps three of the same (the "Noah's Ark clause") and drops the outermost: a page of
		// unclosed <b> had thousands of them one inside the other (2026-12-26)
		if (this.pendingFormatting.size() > 3) {
			// Inner tags are first. Count them once even when all attributes differ (2026-12-27).
			final Map<FormattingTag, Integer> counts = new HashMap<>();
			this.pendingFormatting.removeIf(info -> counts.merge(FormattingTag.of(info), 1, Integer::sum) > 3);
		}
	}

	private record FormattingTag(short code, Map<String, String> attributes) {
		static FormattingTag of(final Info info) {
			if (info.atts == null) {
				return new FormattingTag(info.prop.code, Map.of());
			}
			final Map<String, String> attributes = new HashMap<>();
			for (int i = 0; i < info.atts.getLength(); ++i) {
				attributes.put(info.atts.getQName(i), info.atts.getValue(i));
			}
			return new FormattingTag(info.prop.code, attributes);
		}
	}

	/** Reopens the formatting elements a tag closed (see {@link #pendingFormatting}). */
	private void reopenPendingFormatting() {
		final List<Info> pending = this.pendingFormatting;
		this.pendingFormatting = null;
		for (int i = pending.size() - 1; i >= 0; --i) {
			final Info info = pending.get(i);
			this.startElement(info.qname, info.atts, null);
		}
	}

	/** Ignorable whitespace. */
	public void ignorableWhitespace(XMLString text, Augmentations augs) throws XNIException {
		this.characters(text, augs);
	} // ignorableWhitespace(XMLString,Augmentations)

	/** End element. */
	public void endElement(QName element, final Augmentations augs) throws XNIException {
		if (this.pendingBody != null && this.holdBodyEvent(element.getRawname().length())
				&& this.holdBodyEnd(element, augs)) {
			return;
		}
		if (this.pendingBody != null) {
			this.pendingBody.inHeadMetadata = false;
		}
		// get element information
		ElementProp prop = this.getElementProp(element);
		if (prop.code == HTMLElements.HEAD && !this.fSeenBodyElement && !this.inHeadTemplate()) {
			this.headEnded = true;
			if (this.inHeadNoscript()) {
				this.directEndElement(augs);
			}
		}
		if (this.pendingFormatting != null && dropsPendingFormatting(prop.code)) {
			this.pendingFormatting = null;
		}
		if (this.pendingFormatting != null) {
			// The end tag of a formatting element not yet reopened removes it, as the HTML Standard's adoption agency
			// does with an element in the list of active formatting elements but not in the stack. Other end tags leave
			// them waiting for content (an empty one no longer follows a closed paragraph).
			for (int i = 0; i < this.pendingFormatting.size(); ++i) {
				if (this.pendingFormatting.get(i).prop.code == prop.code) {
					this.pendingFormatting.remove(i);
					if (this.pendingFormatting.isEmpty()) {
						this.pendingFormatting = null;
					}
					return;
				}
			}
		}

		if (prop.code == HTMLElements.HTML || prop.code == HTMLElements.HEAD) {
			// Do not close the HTML tag until DocumentEnd
			// Do not close the HEAD tag until content starts
			return;
		}
		if (prop.code == HTMLElements.BODY && !this.fDocumentFragment) {
			// </body> closes nothing: what follows it, even after </html>, goes on in the open elements of the body
			// (the HTML Standard's "after body" mode reprocesses it "in body"). Next.js pages stream a second copy
			// of the page there (vercel.com), which used to land outside the body, without its styles (2026-10-09).
			return;
		}

		if (!this.fSeenBodyElement && this.fElementStack.top > 0) {
			// Handle content inside the root element but outside BODY
			Info parent = this.fElementStack.peek();
			if (this.inHead() || (parent.prop.is(ElementProps.FLAG_HEAD) && !parent.prop.is(ElementProps.FLAG_EMPTY))) {
				boolean match = false;
				for (int i = this.fElementStack.top - 1; i >= 0; i--) {
					Info info = this.fElementStack.data[i];
					if (info.prop.code == HTMLElements.HEAD) {
						break;
					}
					if (info.prop.code == prop.code) {
						match = true;
						break;
					}
				}
				if (!match) {
					return;
				}
				for (;;) {
					this.directEndElement(augs);
					if (parent.prop.code == prop.code) {
						break;
					}
					parent = this.fElementStack.peek();
				}
				return;
			}
		}

		this.closeRemovedForms();
		if (prop.code == HTMLElements.FORM) {
			this.endForm();
			return;
		}

		// Find the matching start tag
		int close = 0;
		boolean passedSpecial = false;
		final boolean anyOtherEndTag = isAnyOtherEndTag(prop, element);
		for (int i = this.fElementStack.top - 1; i >= 0; i--) {
			final Info info = this.fElementStack.data[i];
			if (info.prop.code == HTMLElements.HTML || info.prop.code == HTMLElements.HEAD) {
				// Do not close the HTML tag until DocumentEnd
				// Do not close the HEAD tag until content starts
				break;
			}
			if (info.prop.code == prop.code ? (prop.code != HTMLElements.UNKNOWN
					|| info.qname.getRawname().equalsIgnoreCase(element.getRawname()))
					: !passedSpecial && (info.prop.code == HTMLElements.UNKNOWN || prop.code == HTMLElements.UNKNOWN)
							&& info.qname.getRawname().equalsIgnoreCase(element.getRawname())) {
				// Same tag. Elements unknown here (svg, path, custom elements) share one code: they match by name
				// (2026-11-26: </svg> after an unclosed <path> closed the path and left the svg open to the end).
				// An element opened before the element properties changed (foliojet switches to html4.xml at the body
				// start tag) may have been unknown then: a mark started before the body and ended after it stayed open
				// to the end (2026-12-20, codex review of the self-closing change). Like any other end tag of the HTML Standard,
				// it does not go through a special element (a button: the second review)
				close = this.fElementStack.top - i;
				prop = info.prop;
				break;
			}
			// A form </form> took off the stack is not there any more (codex's third review)
			passedSpecial |= !info.removed && this.isSpecial(info, i);
			if (passedSpecial && anyOtherEndTag) {
				// The HTML Standard's "any other end tag" (span, noscript, label ...) is ignored when a special element is
				// open above its start tag (2026-12-22, measured round 114 of COPPER 4, unas.eu: the no-script fallback
				// <noscript><div class="loaded"></noscript> after <body> left the div open around the page in Chrome,
				// which hid the loader; </noscript> closed the div, and the white loader covered every page)
				break;
			}
			if (prop.contains(ElementProps.SET_ALTERNATES)
					&& prop.contains(ElementProps.SET_ALTERNATES, info.prop.code)) {
				// Alternative tag
				close = this.fElementStack.top - i;
				prop = info.prop;
				element = info.qname;
				break;
			}
			if (prop.contains(ElementProps.SET_CLOSE_CLOSES)
					&& prop.contains(ElementProps.SET_CLOSE_CLOSES, info.prop.code)) {
				// Close the parent tag
				continue;
			}
			if (prop.contains(ElementProps.SET_STOP_CLOSE_BY)
					&& prop.contains(ElementProps.SET_STOP_CLOSE_BY, info.prop.code)
					// A button bounds only the p a start tag closes ("p in button scope"); an end tag goes through it,
					// as the HTML Standard's default scope does (2026-12-14, measured round 51 of COPPER 4, echostar.com:
					// a <button> closed by </a> stayed open, and the rest of the page went into the clipped navigation)
					// </p> alone looks for its p in button scope: in a button it is a paragraph of its own (2026-12-26,
					// doctorofcredit.com: <p><button></p> closed the button)
					&& (info.prop.code != HTMLElements.BUTTON || prop.code == HTMLElements.P)) {
				// Stop searching
				break;
			}
			if (prop.contains(ElementProps.SET_DIGS_FOR) && prop.contains(ElementProps.SET_DIGS_FOR, info.prop.code)) {
				// Stop searching
				break;
			}
		}

		// If there is no matching start tag
		if (close == 0) {
			if (prop.is(ElementProps.FLAG_END_TO_EMPTY)) {
				// Replace the end tag with an empty tag
				this.startElement(element, null, null);
				if (!prop.is(ElementProps.FLAG_EMPTY)) {
					this.endElement(element, augs);
				}
			}
			return;
		}

		// Ignore the end tag
		Info parent = this.fElementStack.peek();
		if (parent.prop.code != prop.code) {
			if (parent.prop.contains(ElementProps.SET_DISCARDS_CLOSE)
					&& parent.prop.contains(ElementProps.SET_DISCARDS_CLOSE, prop.code)) {
				return;
			}
		}

		// Close tags
		final int closedIndex = this.fElementStack.top - close;
		final boolean formattingEnd = isFormattingElement(prop.code);
		List<Info> continueTags = null;
		for (int i = 0; i < close; i++) {
			final Info info = this.fElementStack.pop();
			this.callEndElement(info.qname, null);
			if (i == close - 1) {
				break;
			}
			if (formattingEnd) {
				// The end tag of a formatting element (b, a, font ...): blocks opened inside it go on after it,
				// as the adoption agency algorithm keeps them (reopen everything, as before).
				// Close the parent tag
				if (prop.contains(ElementProps.SET_CLOSE_CLOSES)
						&& prop.contains(ElementProps.SET_CLOSE_CLOSES, parent.prop.code)) {
					continue;
				}
				if (!isFormattingElement(info.prop.code) && !this.isSpecial(info, this.fElementStack.top)) {
					// The others (span, label, custom elements, svg ...) end for good, as the adoption agency removes
					// them from the stack: reopened, a hidden span closed by </a> hid the rest of the document, and
					// each </b> reopened every span opened inside the b's, a square of copies (2026-12-20, codex review
					// of the self-closing change, which keeps <span/> open)
					continue;
				}
			} else if (!reopensFormattingAfter(prop.code) || !isFormattingElement(info.prop.code)) {
				// Any other end tag (div, ul, p, li, span ...) pops the elements above its start tag for good
				// (HTML Standard, "in body": "pop elements from the stack of open elements until" the matching
				// element). Only formatting elements come back, the way "reconstruct the active formatting
				// elements" restores them before the next content; table cells, captions, tables, applets,
				// marquees and objects are markers that end that list. Until 2026-10-09 every element was reopened,
				// so after "<div><ul class=x><li>a</div><p>b" the paragraph went into a new ul.x/li (and vanished
				// with a "display: none" on .x, the wordpress.org table of contents).
				continue;
			}
			if (info.removed) {
				// A form a </form> took off the stack: it is not open any more
				continue;
			}
			if (info == this.fFormPointer) {
				// The reopened copy becomes the form element pointer
				this.fFormPointer = null;
			}
			if (continueTags == null) {
				continueTags = new ArrayList<Info>();
			}
			continueTags.add(info);
		}
		if (setsFormattingAside(prop.code)) {
			// Those of templates an end tag closed on the way are dropped (codex's third review: an inner template a </div>
			// closed handed its hidden b to the outer one's end)
			while (!this.formattingMarks.isEmpty() && this.formattingMarks.getLast().index > closedIndex) {
				this.formattingMarks.removeLast();
			}
			if (!this.formattingMarks.isEmpty() && this.formattingMarks.getLast().index == closedIndex) {
				this.pendingFormatting = this.formattingMarks.removeLast().pending;
			}
		}
		if (continueTags != null) {
			if (!formattingEnd) {
				this.keepFormatting(continueTags);
				return;
			}
			for (int i = continueTags.size() - 1; i >= 0; --i) {
				Info info = (Info) continueTags.get(i);
				this.startElement(info.qname, info.atts, null);
			}
		}
	} // endElement(QName,Augmentations)

	// @since Xerces 2.1.0

	/** Sets the document source. */
	public void setDocumentSource(XMLDocumentSource source) {
		fDocumentSource = source;
	} // setDocumentSource(XMLDocumentSource)

	/** Returns the document source. */
	public XMLDocumentSource getDocumentSource() {
		return this.fDocumentSource;
	} // getDocumentSource():XMLDocumentSource

	// removed since Xerces-J 2.3.0

	/** Start document. */
	public void startDocument(XMLLocator locator, String encoding, Augmentations augs) throws XNIException {
		this.startDocument(locator, encoding, null, augs);
	} // startDocument(XMLLocator,String,Augmentations)

	/** Start prefix mapping. */
	public void startPrefixMapping(String prefix, String uri, Augmentations augs) throws XNIException {
		throw new UnsupportedOperationException();
	} // startPrefixMapping(String,String,Augmentations)

	/** End prefix mapping. */
	public void endPrefixMapping(String prefix, Augmentations augs) throws XNIException {
		throw new UnsupportedOperationException();
	} // endPrefixMapping(String,Augmentations)

	//
	// Protected methods
	//

	/** Returns an HTML element. */
	protected ElementProp getElementProp(final QName elementName) {
		final short code = this.getElementCode(elementName);
		if (code == HTMLElements.UNKNOWN) {
			return this.fElementProps.getElementProp(this.getLocalName(elementName));
		}
		return this.fElementProps.getElementProp(code);
	}

	private String getLocalName(final QName elementName) {
		String name = elementName.getRawname();
		if (this.fNamespaces && NamespaceBinder.XHTML_1_0_URI.equals(elementName.getUri())) {
			final int index = name.indexOf(':');
			if (index != -1) {
				name = name.substring(index + 1);
			}
		}
		return name;
	}

	private short getElementCode(final QName elementName) {
		return ElementProps.getHTMLElement(this.getLocalName(elementName)).code;
	}

	/** Call document handler start element. */
	protected final void callStartElement(final QName element, XMLAttributes attrs, final Augmentations augs)
			throws XNIException {
		if (attrs == null) {
			attrs = this.emptyAttributes();
		}
		this.normalizeAttributes(attrs);
		this.fDocumentHandler.startElement(element, attrs, augs);
	} // callStartElement(QName,XMLAttributes,Augmentations)

	/** Call document handler end element. */
	protected final void callEndElement(QName element, Augmentations augs) throws XNIException {
		this.fDocumentHandler.endElement(element, augs);
	} // callEndElement(QName,Augmentations)

	protected final void directStartElement(final ElementProp prop, final QName element, XMLAttributes attrs,
			final Augmentations augs) throws XNIException {
		XMLDocumentHandler handler = this.fDocumentHandler.getDocumentHandler();
		if (attrs == null) {
			attrs = this.emptyAttributes();
		}
		this.normalizeAttributes(attrs);
		if (!prop.is(ElementProps.FLAG_EMPTY)) {
			this.fElementStack.push(new Info(prop, element, null));
			handler.startElement(element, attrs, augs);
		} else {
			handler.emptyElement(element, attrs, augs);
		}
		return;
	}

	private void normalizeAttributes(XMLAttributes attrs) {
		if (attrs == null) {
			return;
		}
		for (int i = 0; i < attrs.getLength(); ++i) {
			QName name = attrs.getName(i);
			String prefix = name.getPrefix();
			if (prefix == null) {
				prefix = "";
			}
			String localpart = name.getLocalpart();
			if (localpart == null) {
				localpart = "";
			}
			String rawname = name.getRawname();
			if (rawname == null) {
				rawname = localpart;
			}
			String uri = name.getUri();
			if (uri == null) {
				uri = "";
			}
			name.setValues(prefix, localpart, rawname, uri);
			attrs.setName(i, name);
		}
	}

	protected final void directEndElement(Augmentations augs) throws XNIException {
		final Info info = this.fElementStack.pop();
		final XMLDocumentHandler handler = this.fDocumentHandler.getDocumentHandler();
		handler.endElement(info.qname, augs);
		return;
	}

	/** Phrasing elements outside the list of active formatting elements. Some share the UNKNOWN code. */
	private static final java.util.Set<String> OTHER_PHRASING = new java.util.HashSet<>(java.util.Arrays.asList(
			"abbr", "acronym", "applet", "audio", "bdi", "bdo", "blink", "button", "canvas", "cite", "data",
			"datalist", "del", "dfn", "iframe", "ins", "kbd", "label", "map", "mark", "math", "meter", "noscript",
			"object", "output", "picture", "progress", "q", "rb", "rbc", "rp", "rt", "rtc", "ruby", "samp", "script",
			"select", "slot", "span", "sub", "sup", "svg", "template", "textarea", "time", "var", "video"));

	/**
	 * The HTML Standard's special category (§13.2.4.2): the elements the adoption agency keeps open past the end tag
	 * of a formatting element, the furthest block and those below it.
	 */
	private static final java.util.Set<String> SPECIAL = new java.util.HashSet<>(java.util.Arrays.asList("address",
			"applet", "area", "article", "aside", "base", "basefont", "bgsound", "blockquote", "body", "br", "button",
			"caption", "center", "col", "colgroup", "dd", "details", "dir", "div", "dl", "dt", "embed", "fieldset",
			"figcaption", "figure", "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "head",
			"header", "hgroup", "hr", "html", "iframe", "img", "input", "keygen", "li", "link", "listing", "main",
			"marquee", "menu", "meta", "nav", "noembed", "noframes", "noscript", "object", "ol", "p", "param",
			"plaintext", "pre", "script", "search", "section", "select", "source", "style", "summary", "table", "tbody",
			"td", "template", "textarea", "tfoot", "th", "thead", "title", "tr", "track", "ul", "wbr", "xmp", "mi", "mo",
			"mn", "ms", "mtext", "annotation-xml", "foreignobject", "desc"));

	/**
	 * The end tags the HTML Standard's "in body" mode handles by name (and those of the table, select and frameset
	 * modes): every other end tag of a known HTML element is "any other end tag". Elements unknown to the element table
	 * (custom elements, svg, math) keep their own rule in endElement.
	 */
	private static final java.util.Set<String> NAMED_END_TAGS = new java.util.HashSet<>(java.util.Arrays.asList(
			"html", "head", "body", "template", "address", "article", "aside", "blockquote", "button", "center",
			"details", "dialog", "dir", "div", "dl", "fieldset", "figcaption", "figure", "footer", "header", "hgroup",
			"listing", "main", "menu", "nav", "ol", "pre", "search", "section", "summary", "ul", "form", "p", "li", "dd",
			"dt", "h1", "h2", "h3", "h4", "h5", "h6", "a", "b", "big", "code", "em", "font", "i", "nobr", "s", "small",
			"strike", "strong", "tt", "u", "applet", "marquee", "object", "br", "table", "caption", "col", "colgroup",
			"tbody", "thead", "tfoot", "tr", "td", "th", "select", "option", "optgroup", "frameset", "frame", "script",
			"style", "title", "textarea", "xmp", "iframe", "noembed", "noframes", "plaintext"));

	private static boolean isAnyOtherEndTag(final ElementProp prop, final QName element) {
		if (prop.code == HTMLElements.UNKNOWN) {
			return false;
		}
		final String local = element.getLocalpart() == null ? element.getRawname() : element.getLocalpart();
		return local != null && !NAMED_END_TAGS.contains(local.toLowerCase(java.util.Locale.ROOT));
	}

	/** The special elements of MathML and SVG: special only inside a math or an svg element. */
	private static final java.util.Set<String> MATH_SPECIAL = new java.util.HashSet<>(
			java.util.Arrays.asList("mi", "mo", "mn", "ms", "mtext", "annotation-xml"));
	private static final java.util.Set<String> SVG_SPECIAL = new java.util.HashSet<>(
			java.util.Arrays.asList("foreignobject", "desc"));

	/**
	 * Whether the element at {@code index} of the stack is special. The MathML and SVG ones only inside math or svg
	 * (codex review 2026-12-22: an HTML {@code <mi>} in a hidden span kept the span open over the rest of the page).
	 */
	private boolean isSpecial(final Info info, final int index) {
		final String local = localName(info);
		if (local == null || !SPECIAL.contains(local)) {
			return false;
		}
		if (MATH_SPECIAL.contains(local)) {
			// the lowest math element is kept by the stack: a scan here made broken pages cubic (codex review)
			return this.fElementStack.firstMath() >= 0 && this.fElementStack.firstMath() < index;
		}
		if (SVG_SPECIAL.contains(local)) {
			return this.fElementStack.firstSvg() >= 0 && this.fElementStack.firstSvg() < index;
		}
		return true;
	}

	private static String localName(final Info info) {
		final String local = info.qname.getLocalpart() == null ? info.qname.getRawname() : info.qname.getLocalpart();
		return local == null ? null : local.toLowerCase(java.util.Locale.ROOT);
	}

	/** The HTML start tags that end a math or an svg left open (HTML Standard §13.2.6.5; a font only with one of its attributes). */
	private static final java.util.Set<String> LEAVES_FOREIGN = java.util.Set.of("b", "big", "blockquote", "body", "br",
			"center", "code", "dd", "div", "dl", "dt", "em", "embed", "h1", "h2", "h3", "h4", "h5", "h6", "head", "hr", "i",
			"img", "li", "listing", "menu", "meta", "nobr", "ol", "p", "pre", "ruby", "s", "small", "span", "strong",
			"strike", "sub", "sup", "table", "tt", "u", "ul", "var");

	private void leaveForeignContent(final QName element, final XMLAttributes attrs) {
		if (this.fElementStack.peek().content == Info.Content.HTML) {
			return;
		}
		final String local = element.getLocalpart() == null ? element.getRawname() : element.getLocalpart();
		if (local == null || !LEAVES_FOREIGN.contains(local.toLowerCase(java.util.Locale.ROOT))
				&& !("font".equalsIgnoreCase(local) && htmlFont(attrs))) {
			return;
		}
		// Stopping at a nested svg still traps the following HTML in the picture (2026-12-27).
		while (this.fElementStack.top > 0 && this.fElementStack.peek().content != Info.Content.HTML) {
			this.callEndElement(this.fElementStack.pop().qname, null);
		}
	}

	private static boolean htmlFont(final XMLAttributes attrs) {
		for (int i = 0; attrs != null && i < attrs.getLength(); ++i) {
			final String name = attrs.getQName(i);
			if ("color".equalsIgnoreCase(name) || "face".equalsIgnoreCase(name) || "size".equalsIgnoreCase(name)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isHeading(final short code) {
		return code >= HTMLElements.H1 && code <= HTMLElements.H6;
	}

	private static boolean isPhrasingContent(final Info info) {
		if (isFormattingElement(info.prop.code)) {
			return true;
		}
		final String local = info.qname.getLocalpart() == null ? info.qname.getRawname() : info.qname.getLocalpart();
		return local != null && OTHER_PHRASING.contains(local.toLowerCase(java.util.Locale.ROOT));
	}

	/**
	 * Formatting elements of the HTML Standard ("a", "b", "big", "code", "em", "font", "i", "nobr", "s", "small",
	 * "strike", "strong", "tt", "u"): the elements the list of active formatting elements carries over block
	 * boundaries.
	 */
	protected static boolean isFormattingElement(final short code) {
		switch (code) {
		case HTMLElements.A:
		case HTMLElements.B:
		case HTMLElements.BIG:
		case HTMLElements.CODE:
		case HTMLElements.EM:
		case HTMLElements.FONT:
		case HTMLElements.I:
		case HTMLElements.NOBR:
		case HTMLElements.S:
		case HTMLElements.SMALL:
		case HTMLElements.STRIKE:
		case HTMLElements.STRONG:
		case HTMLElements.TT:
		case HTMLElements.U:
			return true;
		default:
			return false;
		}
	}

	/**
	 * The start and end tags of table parts and of the markers drop the formatting elements waiting for content
	 * ({@link #pendingFormatting}): a cell does not take them in, and one closed inside a cell does not go on after the
	 * table (codex review of round 22, 2026-12-08: {@code <td><p><b style="display:none">x</p></td></table>VISIBLE} hid
	 * VISIBLE; before the lazy reopening the b came back inside the cell and its end closed it). A template and a table keep
	 * them aside instead ({@link #formattingMarks}).
	 */
	private static boolean dropsPendingFormatting(final short code) {
		switch (code) {
		case HTMLElements.CAPTION:
		case HTMLElements.COLGROUP:
		case HTMLElements.COL:
		case HTMLElements.TBODY:
		case HTMLElements.THEAD:
		case HTMLElements.TFOOT:
		case HTMLElements.TR:
		case HTMLElements.TD:
		case HTMLElements.TH:
		case HTMLElements.APPLET:
		case HTMLElements.MARQUEE:
		case HTMLElements.OBJECT:
			return true;
		default:
			return false;
		}
	}

	/**
	 * False for the end tags that clear the list of active formatting elements up to the last marker (td, th,
	 * caption, table, applet, marquee, object, template): formatting elements opened inside them do not come back
	 * after them. A b closed inside a template wrapped the rest of the page; with display: none it hid it (2026-12-20,
	 * codex review of the self-closing change).
	 */
	protected static boolean reopensFormattingAfter(final short code) {
		switch (code) {
		case HTMLElements.TD:
		case HTMLElements.TH:
		case HTMLElements.CAPTION:
		case HTMLElements.TABLE:
		case HTMLElements.APPLET:
		case HTMLElements.MARQUEE:
		case HTMLElements.OBJECT:
		case HTMLElements.TEMPLATE:
			return false;
		default:
			return true;
		}
	}

	/**
	 * A form end tag, as the HTML Standard's "in body" mode handles it (2026-10-09): it clears the form element
	 * pointer and, when that form is in scope, pops the elements with implied end tags (p, li, option ...) and takes
	 * the form off the stack. Elements still open inside it stay open, and what follows goes into them, inside the
	 * form (un.org: the "A-Z Site Index" after "&lt;form&gt;&lt;div&gt;&lt;div&gt;...&lt;/form&gt;"). The form
	 * stays on this stack, marked removed, until they are closed ({@link #closeRemovedForms()}).
	 */
	private void endForm() {
		final Info node = this.fFormPointer;
		this.fFormPointer = null;
		if (node == null) {
			return;
		}
		int index = -1;
		for (int i = this.fElementStack.top - 1; i >= 0; --i) {
			final Info info = this.fElementStack.data[i];
			if (info == node) {
				index = i;
				break;
			}
			if (isScopeMarker(info.prop.code)) {
				return;
			}
		}
		if (index < 0) {
			return;
		}
		while (this.fElementStack.top - 1 > index && hasImpliedEndTag(this.fElementStack.peek().prop.code)) {
			final Info info = this.fElementStack.pop();
			this.callEndElement(info.qname, null);
		}
		if (this.fElementStack.top - 1 == index) {
			final Info info = this.fElementStack.pop();
			this.callEndElement(info.qname, null);
		} else {
			node.removed = true;
		}
	}

	/**
	 * Closes the forms a form end tag took off the stack once the elements left open inside them are closed, before
	 * the next content goes in.
	 */
	private void closeRemovedForms() {
		while (this.fElementStack.top > 0 && this.fElementStack.peek().removed) {
			final Info info = this.fElementStack.pop();
			this.callEndElement(info.qname, null);
		}
	}

	/** "Close a p element" when one is in button scope: pops it and every element opened inside it. */
	private void closeParagraphInButtonScope() {
		for (int i = this.fElementStack.top - 1; i >= 0; --i) {
			final short code = this.fElementStack.data[i].prop.code;
			if (code == HTMLElements.P) {
				this.closeForStart(this.fElementStack.top - i, this.fElementStack.data[i].prop);
				return;
			}
			if (code == HTMLElements.BUTTON || isScopeMarker(code)) {
				return;
			}
		}
	}

	/** The elements that end the HTML Standard's default scope ("has an element in scope"). */
	private static boolean isScopeMarker(final short code) {
		switch (code) {
		case HTMLElements.APPLET:
		case HTMLElements.CAPTION:
		case HTMLElements.HTML:
		case HTMLElements.TABLE:
		case HTMLElements.TD:
		case HTMLElements.TH:
		case HTMLElements.MARQUEE:
		case HTMLElements.OBJECT:
		case HTMLElements.TEMPLATE:
			return true;
		default:
			return false;
		}
	}

	/** The elements "generate implied end tags" pops. */
	private static boolean hasImpliedEndTag(final short code) {
		switch (code) {
		case HTMLElements.DD:
		case HTMLElements.DT:
		case HTMLElements.LI:
		case HTMLElements.OPTGROUP:
		case HTMLElements.OPTION:
		case HTMLElements.P:
		case HTMLElements.RB:
		case HTMLElements.RP:
		case HTMLElements.RT:
		case HTMLElements.RTC:
			return true;
		default:
			return false;
		}
	}

	/**
	 * Public identifiers that put a document in quirks mode (HTML Standard, "The initial insertion mode"), lower
	 * case; the ones that start with these.
	 */
	private static final String[] QUIRKS_PUBLIC_PREFIXES = { "+//silmaril//dtd html pro v0r11 19970101//",
			"-//as//dtd html 3.0 aswedit + extensions//", "-//advasoft ltd//dtd html 3.0 aswedit + extensions//",
			"-//ietf//dtd html 2.0 level 1//", "-//ietf//dtd html 2.0 level 2//", "-//ietf//dtd html 2.0 strict level 1//",
			"-//ietf//dtd html 2.0 strict level 2//", "-//ietf//dtd html 2.0 strict//", "-//ietf//dtd html 2.0//",
			"-//ietf//dtd html 2.1e//", "-//ietf//dtd html 3.0//", "-//ietf//dtd html 3.2 final//",
			"-//ietf//dtd html 3.2//", "-//ietf//dtd html 3//", "-//ietf//dtd html level 0//",
			"-//ietf//dtd html level 1//", "-//ietf//dtd html level 2//", "-//ietf//dtd html level 3//",
			"-//ietf//dtd html strict level 0//", "-//ietf//dtd html strict level 1//",
			"-//ietf//dtd html strict level 2//", "-//ietf//dtd html strict level 3//", "-//ietf//dtd html strict//",
			"-//ietf//dtd html//", "-//metrius//dtd metrius presentational//",
			"-//microsoft//dtd internet explorer 2.0 html strict//", "-//microsoft//dtd internet explorer 2.0 html//",
			"-//microsoft//dtd internet explorer 2.0 tables//", "-//microsoft//dtd internet explorer 3.0 html strict//",
			"-//microsoft//dtd internet explorer 3.0 html//", "-//microsoft//dtd internet explorer 3.0 tables//",
			"-//netscape comm. corp.//dtd html//", "-//netscape comm. corp.//dtd strict html//",
			"-//o'reilly and associates//dtd html 2.0//", "-//o'reilly and associates//dtd html extended 1.0//",
			"-//o'reilly and associates//dtd html extended relaxed 1.0//",
			"-//sq//dtd html 2.0 hotmetal + extensions//",
			"-//softquad software//dtd hotmetal pro 6.0::19990601::extensions to html 4.0//",
			"-//softquad//dtd hotmetal pro 4.0::19971010::extensions to html 4.0//",
			"-//spyglass//dtd html 2.0 extended//", "-//sun microsystems corp.//dtd hotjava html//",
			"-//sun microsystems corp.//dtd hotjava strict html//", "-//w3c//dtd html 3 1995-03-24//",
			"-//w3c//dtd html 3.2 draft//", "-//w3c//dtd html 3.2 final//", "-//w3c//dtd html 3.2//",
			"-//w3c//dtd html 3.2s draft//", "-//w3c//dtd html 4.0 frameset//", "-//w3c//dtd html 4.0 transitional//",
			"-//w3c//dtd html experimental 19960712//", "-//w3c//dtd html experimental 970421//",
			"-//w3c//dtd w3 html//", "-//w3o//dtd w3 html 3.0//", "-//webtechs//dtd mozilla html 2.0//",
			"-//webtechs//dtd mozilla html//" };

	/** Whether a doctype puts the document in quirks mode (HTML Standard, "The initial insertion mode"). */
	private static boolean isQuirksDoctype(final String name, final String publicId, final String systemId) {
		if (name == null || !name.equalsIgnoreCase("html")) {
			return true;
		}
		final String pub = publicId == null ? null : publicId.toLowerCase(java.util.Locale.ROOT);
		final String sys = systemId == null ? null : systemId.toLowerCase(java.util.Locale.ROOT);
		if ("http://www.ibm.com/data/dtd/v11/ibmxhtml1-transitional.dtd".equals(sys)) {
			return true;
		}
		if (pub == null) {
			return false;
		}
		if (pub.equals("-//w3o//dtd w3 html strict 3.0//en//") || pub.equals("-/w3c/dtd html 4.0 transitional/en")
				|| pub.equals("html")) {
			return true;
		}
		for (final String prefix : QUIRKS_PUBLIC_PREFIXES) {
			if (pub.startsWith(prefix)) {
				return true;
			}
		}
		return sys == null && (pub.startsWith("-//w3c//dtd html 4.01 frameset//")
				|| pub.startsWith("-//w3c//dtd html 4.01 transitional//"));
	}

	/** Returns a set of empty attributes. */
	protected final XMLAttributes emptyAttributes() {
		this.fEmptyAttrs.removeAllAttributes();
		return this.fEmptyAttrs;
	} // emptyAttributes():XMLAttributes

	//
	// Protected static methods
	//

	/** Modifies the given name based on the specified mode. */
	protected static final String modifyName(String name, short mode) {
		switch (mode) {
		case NAMES_UPPERCASE:
			return name.toUpperCase();
		case NAMES_LOWERCASE:
			return name.toLowerCase();
		}
		return name;
	} // modifyName(String,short):String

	/**
	 * Converts HTML names string value to constant value.
	 * 
	 * @see #NAMES_NO_CHANGE
	 * @see #NAMES_LOWERCASE
	 * @see #NAMES_UPPERCASE
	 */
	protected static final short getNamesValue(String value) {
		if (value.equals("lower")) {
			return NAMES_LOWERCASE;
		}
		if (value.equals("upper")) {
			return NAMES_UPPERCASE;
		}
		return NAMES_NO_CHANGE;
	} // getNamesValue(String):short

	protected static boolean isWhitespace(final XMLString text) {
		for (int i = 0; i < text.length(); i++) {
			if (!Character.isWhitespace(text.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	private class RecoderFilter extends DefaultFilter {
		public void comment(XMLString text, Augmentations augs) throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.comment(text, augs);
				return;
			}
			super.comment(text, augs);
		}

		public void processingInstruction(String target, XMLString data, Augmentations augs) throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.processingInstruction(target, data, augs);
				return;
			}
			super.processingInstruction(target, data, augs);
		}

		public void startCDATA(Augmentations augs) throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.startCDATA(augs);
				return;
			}
			super.startCDATA(augs);
		}

		public void endCDATA(Augmentations augs) throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.endCDATA(augs);
				return;
			}
			super.endCDATA(augs);
		}

		public void emptyElement(final QName element, XMLAttributes attrs, final Augmentations augs)
				throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.emptyElement(element, attrs, augs);
				return;
			}
			if (attrs == null) {
				attrs = emptyAttributes();
			}
			super.emptyElement(element, attrs, augs);
		}

		public void startElement(final QName element, XMLAttributes attrs, final Augmentations augs)
				throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.startElement(element, attrs, augs);
				return;
			}
			if (attrs == null) {
				attrs = emptyAttributes();
			}
			super.startElement(element, attrs, augs);
		}

		public void characters(final XMLString text, final Augmentations augs) throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.characters(text, augs);
				return;
			}
			super.characters(text, augs);
		}

		public void endElement(QName element, Augmentations augs) throws XNIException {
			if (fRecorder.isRecording()) {
				fRecorder.endElement(element, augs);
				return;
			}
			super.endElement(element, augs);
		}

	}

} // class HTMLTagBalancer


