import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** The COMPOSITE. */
public class Phase extends AbstractPlanNode {
    private final Map<String, PlanNode> childrenByName = new LinkedHashMap<>();
    private final List<PlanNode> childList = new ArrayList<>();

    private boolean cachedValid = false;
    private long cachedTotal = 0L;
    private int recomputeCount = 0;

    public Phase(String name) {
        super(name);
    }

    public Phase add(PlanNode child) {
        if (child == null) {
            throw new NullPointerException("child must not be null");
        }
        if (isSelfOrAncestor(child)) {
            throw new IllegalArgumentException("Cannot add self or ancestor as child: " + child.name());
        }
        if (child.parent().isPresent()) {
            throw new IllegalStateException("Child already has a parent: " + child.name());
        }
        if (childrenByName.containsKey(child.name())) {
            throw new IllegalArgumentException("Duplicate child name in phase " + name() + ": " + child.name());
        }

        childrenByName.put(child.name(), child);
        childList.add(child);
        if (child instanceof AbstractPlanNode node) {
            node.setRawParent(this);
        }
        invalidateUpward();
        return this;
    }

    public boolean remove(PlanNode child) {
        if (child == null) {
            return false;
        }
        PlanNode existing = childrenByName.get(child.name());
        if (existing != child) {
            return false;
        }
        childrenByName.remove(child.name());
        childList.remove(child);
        if (child instanceof AbstractPlanNode node) {
            node.setRawParent(null);
        }
        invalidateUpward();
        return true;
    }

    public List<PlanNode> children() {
        return Collections.unmodifiableList(new ArrayList<>(childList));
    }

    public Optional<PlanNode> find(String relativePath) {
        if (relativePath == null) {
            return Optional.empty();
        }
        if (relativePath.isEmpty()) {
            return Optional.of(this);
        }
        String[] segments = relativePath.split("/", -1);
        PlanNode current = this;
        for (String seg : segments) {
            if (seg.isEmpty() || !(current instanceof Phase phase)) {
                return Optional.empty();
            }
            current = phase.childrenByName.get(seg);
            if (current == null) {
                return Optional.empty();
            }
        }
        return Optional.of(current);
    }

    public int recomputeCount() {
        return recomputeCount;
    }

    private static final class TotalFrame {
        final Phase phase;
        int index = 0;
        long sum = 0L;

        TotalFrame(Phase phase) {
            this.phase = phase;
        }
    }

    @Override
    public long totalCents() {
        if (cachedValid) {
            return cachedTotal;
        }
        Deque<TotalFrame> stack = new ArrayDeque<>();
        stack.push(new TotalFrame(this));

        while (!stack.isEmpty()) {
            TotalFrame top = stack.peek();
            Phase p = top.phase;
            if (p.cachedValid) {
                long val = p.cachedTotal;
                stack.pop();
                if (!stack.isEmpty()) {
                    stack.peek().sum += val;
                }
                continue;
            }
            if (top.index < p.childList.size()) {
                PlanNode child = p.childList.get(top.index++);
                if (child instanceof Phase childPhase) {
                    if (childPhase.cachedValid) {
                        top.sum += childPhase.cachedTotal;
                    } else {
                        stack.push(new TotalFrame(childPhase));
                    }
                } else {
                    top.sum += child.totalCents();
                }
            } else {
                p.cachedTotal = top.sum;
                p.cachedValid = true;
                p.recomputeCount++;
                stack.pop();
                if (!stack.isEmpty()) {
                    stack.peek().sum += top.sum;
                }
            }
        }
        return cachedTotal;
    }

    @Override
    public int leafCount() {
        int count = 0;
        Deque<PlanNode> stack = new ArrayDeque<>();
        stack.push(this);
        while (!stack.isEmpty()) {
            PlanNode cur = stack.pop();
            if (cur instanceof Phase p) {
                for (int i = p.childList.size() - 1; i >= 0; i--) {
                    stack.push(p.childList.get(i));
                }
            } else {
                count++;
            }
        }
        return count;
    }

    @Override
    public Stream<PlanNode> preOrder() {
        Deque<PlanNode> stack = new ArrayDeque<>();
        stack.push(this);
        Iterator<PlanNode> it = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return !stack.isEmpty();
            }

            @Override
            public PlanNode next() {
                if (stack.isEmpty()) {
                    throw new NoSuchElementException();
                }
                PlanNode node = stack.pop();
                if (node instanceof Phase p) {
                    for (int i = p.childList.size() - 1; i >= 0; i--) {
                        stack.push(p.childList.get(i));
                    }
                }
                return node;
            }
        };
        return StreamSupport.stream(
                Spliterators.spliteratorUnknownSize(it, Spliterator.ORDERED | Spliterator.NONNULL),
                false
        );
    }

    @Override
    public PlanNode deepCopy() {
        record CopyPair(Phase orig, Phase copy) {
        }
        Phase rootCopy = new Phase(name());
        Deque<CopyPair> stack = new ArrayDeque<>();
        stack.push(new CopyPair(this, rootCopy));

        while (!stack.isEmpty()) {
            CopyPair pair = stack.pop();
            for (PlanNode child : pair.orig.childList) {
                if (child instanceof Phase childPhase) {
                    Phase childCopy = new Phase(childPhase.name());
                    pair.copy.add(childCopy);
                    stack.push(new CopyPair(childPhase, childCopy));
                } else {
                    pair.copy.add(child.deepCopy());
                }
            }
        }
        return rootCopy;
    }

    @Override
    public <R> R accept(PlanVisitor<R> visitor) {
        return visitor.visitPhase(this);
    }

    void invalidateUpward() {
        for (Phase cur = this; cur != null; cur = cur.rawParent()) {
            cur.cachedValid = false;
        }
    }

    void validateCanAcceptForMove(PlanNode node) {
        if (isSelfOrAncestor(node)) {
            throw new IllegalArgumentException("Cannot move phase into itself or its descendant: " + node.name());
        }
        if (childrenByName.containsKey(node.name())) {
            throw new IllegalArgumentException("Target phase already contains a child named: " + node.name());
        }
    }

    private boolean isSelfOrAncestor(PlanNode candidate) {
        for (Phase cur = this; cur != null; cur = cur.rawParent()) {
            if (cur == candidate) {
                return true;
            }
        }
        return false;
    }
}
