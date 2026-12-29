package net.zamasoft.balancer;

import org.htmlunit.cyberneko.filters.DefaultFilter;
import org.htmlunit.cyberneko.xerces.xni.Augmentations;
import org.htmlunit.cyberneko.xerces.xni.QName;
import org.htmlunit.cyberneko.xerces.xni.XMLAttributes;
import org.htmlunit.cyberneko.xerces.xni.XMLDocumentHandler;

/** Keep the HTML template as a sibling, but never balance its fragment against the document (2026-12-27). */
public final class TemplateFilter extends DefaultFilter {
	private final TagBalancer balancer;
	private XMLDocumentHandler document;
	private int depth;
	private int svgDepth;
	private int mathDepth;

	public TemplateFilter(final TagBalancer balancer) {
		this.balancer = balancer;
	}

	@Override
	public void reset(final org.htmlunit.cyberneko.xerces.xni.parser.XMLParserConfiguration configuration) {
		super.reset(configuration);
		this.depth = this.svgDepth = this.mathDepth = 0;
		this.document = null;
	}

	boolean inForeignContent() {
		return this.depth == 0 ? this.balancer.inForeignContent() : this.svgDepth > 0 || this.mathDepth > 0;
	}

	private boolean template(final QName element) {
		if (!"template".equalsIgnoreCase(element.getRawname())) {
			return false;
		}
		final InfoStack stack = this.balancer.fElementStack;
		// (An svg that waits for the body tag is not on the stack yet)
		return this.depth > 0
				|| (stack.top == 0 || stack.peek().content == Info.Content.HTML) && !this.balancer.isForeignContentPending();
	}

	@Override
	public void startElement(final QName element, final XMLAttributes attrs, final Augmentations augs) {
		if (this.template(element)) {
			if (this.depth++ == 0) {
				super.startElement(element, attrs, augs);
				this.document = this.getDocumentHandler();
				this.setDocumentHandler(null);
			}
		} else if (this.depth == 0) {
			super.startElement(element, attrs, augs);
		} else if ("math".equalsIgnoreCase(element.getRawname())) {
			++this.mathDepth;
		} else if ("svg".equalsIgnoreCase(element.getRawname()) && ++this.svgDepth == 1) {
			this.svg(true);
		}
	}

	@Override
	public void emptyElement(final QName element, final XMLAttributes attrs, final Augmentations augs) {
		if (this.template(element) && this.svgDepth == 0 && this.mathDepth == 0) {
			// HTML ignores the slash on <template/> (2026-12-27).
			this.startElement(element, attrs, augs);
		} else if (this.depth == 0) {
			super.emptyElement(element, attrs, augs);
		}
	}

	@Override
	public void endElement(final QName element, final Augmentations augs) {
		if (this.depth == 0) {
			super.endElement(element, augs);
		} else if (this.template(element)) {
			if (--this.depth == 0) {
				this.resume();
				super.endElement(element, augs);
			}
		} else if (this.mathDepth > 0 && "math".equalsIgnoreCase(element.getRawname())) {
			--this.mathDepth;
		} else if (this.svgDepth > 0 && "svg".equalsIgnoreCase(element.getRawname()) && --this.svgDepth == 0) {
			this.svg(false);
		}
	}

	// The scanner must still recognize <title/> in an icon or it eats the closing template tag (2026-12-27).
	private void svg(final boolean open) {
		final InfoStack stack = this.balancer.fElementStack;
		if (!stack.hasSvg() && stack.svgListener != null) {
			stack.svgListener.accept(open);
		}
	}

	private void resume() {
		this.mathDepth = 0;
		if (this.svgDepth > 0) {
			this.svgDepth = 0;
			this.svg(false);
		}
		this.setDocumentHandler(this.document);
		this.document = null;
	}

	@Override
	public void endDocument(final Augmentations augs) {
		if (this.depth > 0) {
			this.depth = 0;
			this.resume();
		}
		super.endDocument(augs);
	}
}
