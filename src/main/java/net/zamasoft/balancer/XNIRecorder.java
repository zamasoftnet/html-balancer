package net.zamasoft.balancer;

import java.util.ArrayList;
import java.util.List;

import org.htmlunit.cyberneko.xerces.util.XMLAttributesImpl;
import org.htmlunit.cyberneko.xerces.xni.Augmentations;
import org.htmlunit.cyberneko.xerces.xni.QName;
import org.htmlunit.cyberneko.xerces.xni.XMLAttributes;
import org.htmlunit.cyberneko.xerces.xni.XMLDocumentHandler;
import org.htmlunit.cyberneko.xerces.xni.XMLString;

/**
 * Creates a SAXEvent instance for each event.
 *
 * @author MIYABE Tatsuhiko
 * @version $Id: XNIRecorder.java 1552 2018-04-26 01:43:24Z miyabe $
 */
public class XNIRecorder {
	/**
	 * Stores and replays SAX events.
	 *
	 * @author MIYABE Tatsuhiko
	 * @version $Id: XNIRecorder.java 1552 2018-04-26 01:43:24Z miyabe $
	 */
	protected static interface XNIEvent {
		/**
		 * Executes the event.
		 *
		 * @param handler
		 */
		public void doEvent(XMLDocumentHandler handler);
	}

	protected List<XNIEvent> events = new ArrayList<XNIEvent>();

	private boolean recording = false;

	/**
	 * True while {@link #refeed} replays the events: what the handler gives the recorder then is dropped. It stays
	 * true when the handler throws, so the recorder keeps dropping events and replays nothing until {@link #reset}.
	 */
	private boolean replaying = false;

	public void mark() {
		this.recording = true;
	}

	/**
	 * Puts the recorder in the state of a new one, at the start of a document. A document that ended before its
	 * replay (its input failed, or the handler threw) left its events here and the recorder recording, or replaying:
	 * the next document got those events with its own, a fragment (which is not recorded) lost everything but its
	 * start tags, and after a replay that had failed nothing was replayed any more (2026-12-24).
	 */
	public void reset() {
		this.events.clear();
		this.recording = false;
		this.replaying = false;
	}

	public void refeed(XMLDocumentHandler handler) {
		this.recording = false;
		if (this.replaying) {
			return;
		}
		this.replaying = true;
		final int limit = this.events.size();
		for (int i = 0; i < limit; ++i) {
			this.events.get(i).doEvent(handler);
			this.events.set(i, null);
		}
		this.replaying = false;
		this.events.clear();
	}

	public boolean isRecording() {
		return this.recording;
	}

	private static XMLString copy(XMLString text) {
		return text == null ? null : new XMLString(text.toString());
	}

	private static Augmentations copy(Augmentations augs) {
		return augs == null ? null : new AugmentationsImpl(augs);
	}

	private static XMLAttributes copy(XMLAttributes attributes) {
		if (attributes == null) {
			return null;
		}
		int length = attributes.getLength();
		if (length <= 0) {
			return null;
		}
		XMLAttributesImpl attributes_ = new XMLAttributesImpl();
		QName aqname = new QName();
		for (int i = 0; i < length; i++) {
			attributes.getName(i, aqname);
			String type = attributes.getType(i);
			String value = attributes.getValue(i);
			String nonNormalizedValue = attributes.getNonNormalizedValue(i);
			boolean specified = attributes.isSpecified(i);
			attributes_.addAttribute(aqname, type, value, nonNormalizedValue, specified);
		}
		return attributes_;
	}

	public void characters(XMLString text, Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final XMLString text_ = copy(text);
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.characters(text_, augs_));
	}

	public void comment(XMLString text, Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final XMLString text_ = copy(text);
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.comment(text_, augs_));
	}

	public void endCDATA(Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.endCDATA(augs_));
	}

	public void endElement(QName element, Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final QName element_ = new QName(element);
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.endElement(element_, augs_));
	}

	public void processingInstruction(final String target, XMLString data, Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final XMLString data_ = copy(data);
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.processingInstruction(target, data_, augs_));
	}

	public void startCDATA(Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.startCDATA(augs_));
	}

	public void startElement(QName element, XMLAttributes attributes, Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final QName element_ = new QName(element);
		final XMLAttributes attributes_ = copy(attributes);
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.startElement(element_, attributes_, augs_));
	}

	public void emptyElement(QName element, XMLAttributes attributes, Augmentations augs) {
		if (this.replaying) {
			return;
		}
		final QName element_ = new QName(element);
		final XMLAttributes attributes_ = copy(attributes);
		final Augmentations augs_ = copy(augs);
		this.events.add(handler -> handler.emptyElement(element_, attributes_, augs_));
	}

}


