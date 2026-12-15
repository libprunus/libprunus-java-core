package org.libprunus.document.markdown;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.footnotes.FootnoteReference;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableBody;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.node.Block;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.ListBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.text.visible.VisibleText;

@MarkdownInternal
public final class MarkdownPlainText {
    private MarkdownPlainText() {}

    public static void append(MarkdownTree tree, Consumer<String> fragments) {
        new Renderer(tree, fragments, Purpose.LABEL).append();
    }

    public static void append(MarkdownSource.Plan plan, Consumer<String> fragments) {
        MarkdownSource.appendVisible(plan, fragments);
    }

    public static void appendForExport(MarkdownTree tree, Consumer<String> fragments) {
        new Renderer(tree, fragments, Purpose.EXPORT).append();
    }

    private enum Purpose {
        LABEL,
        EXPORT
    }

    private static final class LinkLabel {
        private final Link link;
        private final String destination;
        private final @Nullable LinkLabel enclosing;
        private int matched;
        private int pendingSpaces;

        private LinkLabel(Link link, @Nullable LinkLabel enclosing) {
            this.link = link;
            destination = link.getDestination();
            this.enclosing = enclosing;
        }

        private void observe(String fragment) {
            while (matched >= 0 && pendingSpaces > 0) {
                matched = destination.startsWith(" ", matched) ? matched + 1 : -1;
                pendingSpaces--;
            }
            pendingSpaces = 0;
            if (matched >= 0) {
                matched = destination.startsWith(fragment, matched) ? matched + fragment.length() : -1;
            }
        }
    }

    private static final class Frame {
        private final Node node;
        private final boolean appendedDefinition;
        private @Nullable Node nextChild;
        private boolean entered;
        private int childrenSeen;
        private int tableRowsSeen;

        private Frame(Node node, boolean appendedDefinition) {
            this.node = node;
            this.appendedDefinition = appendedDefinition;
            nextChild = node.getFirstChild();
        }
    }

    private static final class Renderer {
        private static final Object DEFINITION_LABEL = new Object();

        private final MarkdownTree tree;
        private final VisibleText visible;
        private final Purpose purpose;
        private final Deque<Frame> frames = new ArrayDeque<>();
        private final Map<FootnoteDefinition, Integer> definitionNumbers;
        private final List<FootnoteDefinition> numberedDefinitions;
        private int nextDefinition;
        private @Nullable LinkLabel linkLabel;
        private boolean insideDefinition;

        private Renderer(MarkdownTree tree, Consumer<String> fragments, Purpose purpose) {
            this.tree = Objects.requireNonNull(tree);
            visible = new VisibleText(Objects.requireNonNull(fragments));
            this.purpose = purpose;
            definitionNumbers = tree.holdsFootnotes() ? new IdentityHashMap<>() : Map.of();
            numberedDefinitions = tree.holdsFootnotes() ? new ArrayList<>() : List.of();
        }

        // Separators depend on the first emitted fragment of a subtree, including deferred definitions.
        private void append() {
            push(new Frame(tree.root(), false), "");
            while (!frames.isEmpty()) {
                Frame frame = frames.peek();
                if (!frame.entered) {
                    frame.entered = true;
                    enter(frame);
                }

                Node child = frame.nextChild;
                if (child != null) {
                    frame.nextChild = child.getNext();
                    if (frame.node instanceof TableRow && frame.childrenSeen++ > 0) {
                        visible.literal(VisibleText.CELL_SEPARATOR);
                    }
                    push(new Frame(child, false), separatorFor(frame, child));
                    continue;
                }

                if (frame.node == tree.root() && nextDefinition < numberedDefinitions.size()) {
                    FootnoteDefinition definition = numberedDefinitions.get(nextDefinition++);
                    push(new Frame(definition, true), separatorFor(frame, definition));
                    continue;
                }

                leave(frame);
                frames.pop();
                visible.close();
            }
        }

        private void push(Frame frame, String separator) {
            frames.push(frame);
            visible.open(frame.node, separator);
        }

        private void enter(Frame frame) {
            Node node = frame.node;
            if (node instanceof Paragraph || node instanceof Heading || node instanceof TableCell) {
                visible.boundary();
            }

            if (node instanceof FootnoteDefinition) {
                if (!frame.appendedDefinition) {
                    frame.nextChild = null;
                    return;
                }
                insideDefinition = true;
                visible.open(DEFINITION_LABEL, "");
                emit(VisibleText.footnote(Objects.requireNonNull(definitionNumbers.get(node))));
                visible.close();
            } else if (node instanceof Image
                    || node instanceof HtmlBlock
                    || node instanceof HtmlInline
                    || node instanceof ThematicBreak
                    || node instanceof LinkReferenceDefinition) {
                frame.nextChild = null;
            } else if (node instanceof Text text) {
                emit(text.getLiteral());
            } else if (node instanceof Code code) {
                emit(code.getLiteral());
            } else if (node instanceof FencedCodeBlock codeBlock) {
                emit(codeBlock.getLiteral());
            } else if (node instanceof IndentedCodeBlock codeBlock) {
                emit(codeBlock.getLiteral());
            } else if (node instanceof Link link
                    && purpose == Purpose.EXPORT
                    && !MarkdownLinkTargets.sanitize(link.getDestination()).isEmpty()) {
                linkLabel = new LinkLabel(link, linkLabel);
            } else if (node instanceof SoftLineBreak) {
                if (visible.softBreak()) {
                    for (LinkLabel current = linkLabel; current != null; current = current.enclosing) {
                        current.pendingSpaces++;
                    }
                }
            } else if (node instanceof HardLineBreak) {
                emit(VisibleText.LINE_SEPARATOR);
            } else if (node instanceof TaskListItemMarker marker) {
                emit(VisibleText.taskMarker(marker.isChecked()));
            } else if (node instanceof FootnoteReference reference) {
                if (insideDefinition) {
                    emit(sourceText(reference));
                } else {
                    FootnoteDefinition definition = tree.referencedDefinitions().get(reference.getLabel());
                    if (definition == null) {
                        emit(sourceText(reference));
                    } else {
                        Integer number = definitionNumbers.get(definition);
                        if (number == null) {
                            number = numberedDefinitions.size() + 1;
                            definitionNumbers.put(definition, number);
                            numberedDefinitions.add(definition);
                        }
                        emit(VisibleText.footnote(number));
                    }
                }
            } else if (node instanceof TableRow) {
                for (Frame ancestor : frames) {
                    if (ancestor.node instanceof TableBlock) {
                        if (ancestor.tableRowsSeen++ > 0) {
                            visible.literal(VisibleText.LINE_SEPARATOR);
                        }
                        break;
                    }
                }
            }
        }

        private void leave(Frame frame) {
            LinkLabel label = linkLabel;
            if (label != null && frame.node == label.link) {
                linkLabel = label.enclosing;
                if (label.matched == 0) {
                    emit(label.destination);
                } else if (label.matched != label.destination.length()) {
                    emit(visible.softBreakPending() ? "(" : " (");
                    emit(label.destination);
                    emit(")");
                }
            }
            Node node = frame.node;
            if (node instanceof Paragraph || node instanceof Heading || node instanceof TableCell) {
                visible.boundary();
            }
            if (frame.appendedDefinition) {
                insideDefinition = false;
            }
        }

        private String separatorFor(Frame parent, Node child) {
            if (parent.node instanceof FootnoteDefinition) {
                return visible.lastEmitted() == DEFINITION_LABEL
                        ? VisibleText.INLINE_SEPARATOR
                        : VisibleText.BLOCK_SEPARATOR;
            }
            if (parent.node instanceof TableBlock
                    || parent.node instanceof TableHead
                    || parent.node instanceof TableBody) {
                return "";
            }
            if (parent.node instanceof ListItem && visible.lastEmitted() instanceof TaskListItemMarker) {
                return VisibleText.INLINE_SEPARATOR;
            }
            if (!(child instanceof Block)) {
                return "";
            }
            return parent.node instanceof ListBlock ? VisibleText.LINE_SEPARATOR : VisibleText.BLOCK_SEPARATOR;
        }

        private void emit(String literal) {
            if (literal == null || literal.isEmpty()) {
                return;
            }
            for (LinkLabel current = linkLabel; current != null; current = current.enclosing) {
                current.observe(literal);
            }
            visible.literal(literal);
        }

        private String sourceText(FootnoteReference reference) {
            List<SourceSpan> spans = reference.getSourceSpans();
            SourceSpan first = spans.getFirst();
            SourceSpan last = spans.getLast();
            return tree.source().substring(first.getInputIndex(), last.getInputIndex() + last.getLength());
        }
    }
}
