import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Shared base for Task and Phase holding validated identity, parent link, iterative path(),
 * and atomic moveTo().
 */
abstract class AbstractPlanNode implements PlanNode {
    private final String name;
    private Phase parent;

    protected AbstractPlanNode(String name) {
        if (name == null || name.isBlank() || name.indexOf('/') >= 0) {
            throw new IllegalArgumentException("Invalid node name: " + name);
        }
        this.name = name;
    }

    @Override
    public final String name() {
        return name;
    }

    @Override
    public final Optional<Phase> parent() {
        return Optional.ofNullable(parent);
    }

    final Phase rawParent() {
        return parent;
    }

    final void setRawParent(Phase parent) {
        this.parent = parent;
    }

    @Override
    public final String path() {
        List<String> segments = new ArrayList<>();
        PlanNode cur = this;
        while (cur != null) {
            segments.add(cur.name());
            cur = cur instanceof AbstractPlanNode node ? node.parent : cur.parent().orElse(null);
        }
        Collections.reverse(segments);
        return String.join("/", segments);
    }

    /**
     * Stretch: atomically moves this node into target; if target rejects the move,
     * the node remains attached to its original parent unchanged.
     */
    public final void moveTo(Phase target) {
        if (target == null) {
            throw new NullPointerException("target phase must not be null");
        }
        if (this.parent == target) {
            return;
        }
        target.validateCanAcceptForMove(this);
        Phase previousParent = this.parent;
        if (previousParent != null) {
            previousParent.remove(this);
        }
        try {
            target.add(this);
        } catch (RuntimeException e) {
            if (previousParent != null) {
                previousParent.add(this);
            }
            throw e;
        }
    }
}
