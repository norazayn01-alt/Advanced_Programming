import java.util.Optional;
import java.util.stream.Stream;

/** The component contract shared by leaves and composites. DO NOT MODIFY. */
public interface PlanNode {
    String name();

    /** Leaf: its own cost in cents. Phase: the sum of its children's totals (0 when it has no children). */
    long totalCents();

    /** Number of {@link Task} nodes in this subtree (a Task counts itself). */
    int leafCount();

    Optional<Phase> parent();

    /** Names from the root of this node's tree down to this node, joined by "/". */
    String path();

    /** This node first, then every descendant depth-first, children in insertion order. */
    java.util.stream.Stream<PlanNode> preOrder();

    /** A detached, fully independent copy of this node and everything below it. */
    PlanNode deepCopy();

    <R> R accept(PlanVisitor<R> visitor);
}
