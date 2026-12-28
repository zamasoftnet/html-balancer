package net.zamasoft.balancer;

import net.zamasoft.balancer.ElementProps.ElementProp;

import org.htmlunit.cyberneko.xerces.util.XMLAttributesImpl;
import org.htmlunit.cyberneko.xerces.xni.QName;
import org.htmlunit.cyberneko.xerces.xni.XMLAttributes;

/**
 * Element info for each start element. This information is used when closing
 * unbalanced inline elements. For example:
 * 
 * <pre>
 * &lt;i&gt;unbalanced &lt;b&gt;HTML&lt;/i&gt; content&lt;/b&gt;
 * </pre>
 * <p>
 * It seems that it is a waste of processing and memory to copy the attributes
 * for every start element even if there are no unbalanced inline elements in
 * the document. However, if the attributes are <em>not</em> saved, then
 * important attributes such as style information would be lost.
 * 
 * @author Andy Clark
 */
class Info {

	//
	// Data
	//

	/** The element. */
	public ElementProp prop;

	/** The element qualified name. */
	public final QName qname;

	/** The element attributes. */
	public final XMLAttributes atts;

	/**
	 * A form a form end tag took off the HTML Standard's stack of open elements while elements inside it were still
	 * open: it is closed as soon as they are (2026-10-09).
	 */
	public boolean removed;

	/**
	 * A textarea, pre or listing whose content has not started: a line feed that starts it is dropped, as the HTML
	 * Standard's parser does after the start tag (textarea 2026-10-09; pre and listing 2026-12-24: the scanner was
	 * taken to drop it for them and does not, so every code block that starts on the line after its start tag was
	 * printed with an empty first line).
	 */
	boolean dropsLineFeed;

	enum Content { HTML, SVG, MATH }

	Content content = Content.HTML;

	// An integration point admits HTML only in its own namespace (2026-12-27).
	void setContent(final Content parent) {
		final String name = this.qname.getLocalpart();
		this.content = parent;
		if (parent == Content.HTML) {
			if ("svg".equalsIgnoreCase(name)) {
				this.content = Content.SVG;
			} else if ("math".equalsIgnoreCase(name)) {
				this.content = Content.MATH;
			}
		} else if (name != null) {
			final String local = name.toLowerCase(java.util.Locale.ROOT);
			if (parent == Content.SVG ? SVG_HTML.contains(local) : MATH_HTML.contains(local)) {
				this.content = Content.HTML;
			} else if (parent == Content.MATH && "annotation-xml".equals(local) && this.atts != null) {
				final String encoding = this.atts.getValue("encoding");
				if ("text/html".equalsIgnoreCase(encoding) || "application/xhtml+xml".equalsIgnoreCase(encoding)) {
					this.content = Content.HTML;
				}
			}
		}
	}

	private static final java.util.Set<String> SVG_HTML = java.util.Set.of("foreignobject", "desc", "title");
	private static final java.util.Set<String> MATH_HTML = java.util.Set.of("mi", "mo", "mn", "ms", "mtext");

	//
	// Constructors
	//

	/**
	 * Creates an element information object.
	 * <p>
	 * <strong>Note:</strong> This constructor makes a copy of the element
	 * information.
	 * 
	 * @param prop
	 *            The element qualified name.
	 * @param attributes
	 *            The element attributes.
	 */
	public Info(ElementProp prop, QName qname, XMLAttributes attributes) {
		this.prop = prop;
		this.qname = new QName(qname);
		if (attributes != null) {
			int length = attributes.getLength();
			if (length > 0) {
				QName aqname = new QName();
				XMLAttributesImpl newattrs = new XMLAttributesImpl();
				for (int i = 0; i < length; i++) {
					attributes.getName(i, aqname);
					String type = attributes.getType(i);
					String value = attributes.getValue(i);
					String nonNormalizedValue = attributes.getNonNormalizedValue(i);
					boolean specified = attributes.isSpecified(i);
					newattrs.addAttribute(aqname, type, value, nonNormalizedValue, specified);
				}
				attributes = newattrs;
			} else {
				attributes = null;
			}
		}
		this.atts = attributes;
	} // <init>(HTMLElements.Element,QName,XMLAttributes)

	/**
	 * Simple representation to make debugging easier
	 */
	public String toString() {
		return super.toString() + qname;
	}
} // class Info

/** Unsynchronized stack of element information. */
class InfoStack {

	//
	// Data
	//

	/** The top of the stack. */
	public int top;

	/** The stack data. */
	public Info[] data = new Info[10];

	/** The number of svg elements on the stack. */
	private int svg;

	/**
	 * Count nested math elements so self-closing tags in the outer one still close
	 * (2026-12-20, copper4 round 92, spectrio.com).
	 */
	private int math;

	/** The index of the lowest svg and math element, -1 for none (TagBalancer.isSpecial asks it for each element). */
	private int firstSvg = -1, firstMath = -1;

	/** Told true when the first svg element is pushed and false when the last one is popped, or null. */
	java.util.function.Consumer<Boolean> svgListener;

	//
	// Public methods
	//

	/** Pushes element information onto the stack. */
	public void push(Info info) {
		if (top == data.length) {
			Info[] newarray = new Info[top + 10];
			System.arraycopy(data, 0, newarray, 0, top);
			data = newarray;
		}
		info.setContent(top == 0 ? Info.Content.HTML : peek().content);
		data[top++] = info;
		if (isSvg(info)) {
			if (firstSvg < 0) {
				firstSvg = top - 1;
			}
			if (svg++ == 0 && svgListener != null) {
				svgListener.accept(Boolean.TRUE);
			}
		}
		if (isMath(info)) {
			if (firstMath < 0) {
				firstMath = top - 1;
			}
			++math;
		}
	} // push(Info)

	/** Peeks at the top of the stack. */
	public Info peek() {
		return data[top - 1];
	} // peek():Info

	/** Pops the top item off of the stack. */
	public Info pop() {
		final Info info = data[--top];
		if (top == firstSvg) {
			firstSvg = -1;
		}
		if (top == firstMath) {
			firstMath = -1;
		}
		if (isSvg(info) && --svg == 0 && svgListener != null) {
			svgListener.accept(Boolean.FALSE);
		}
		if (isMath(info)) {
			--math;
		}
		return info;
	} // pop():Info

	/** Empties the stack. */
	public void clear() {
		top = 0;
		math = 0;
		firstSvg = firstMath = -1;
		if (svg != 0) {
			svg = 0;
			if (svgListener != null) {
				svgListener.accept(Boolean.FALSE);
			}
		}
	}

	/** Whether an svg element is on the stack. */
	boolean hasSvg() {
		return svg > 0;
	}

	private static boolean isSvg(final Info info) {
		return "svg".equalsIgnoreCase(info.qname.getLocalpart());
	}

	boolean hasMath() {
		return math > 0;
	}

	int firstSvg() {
		return firstSvg;
	}

	int firstMath() {
		return firstMath;
	}

	private static boolean isMath(final Info info) {
		return "math".equalsIgnoreCase(info.qname.getLocalpart());
	}

	/**
	 * Simple representation to make debugging easier
	 */
	public String toString() {
		final StringBuffer sb = new StringBuffer("InfoStack(");
		for (int i = top - 1; i >= 0; --i) {
			sb.append(data[i]);
			if (i != 0)
				sb.append(", ");
		}
		sb.append(")");
		return sb.toString();
	}

} // class InfoStack


