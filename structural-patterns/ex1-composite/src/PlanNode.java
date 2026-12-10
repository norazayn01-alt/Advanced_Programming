import java.util.Optional;
import java.util.stream.Stream;

public interface PlanNode {
    String name();

    long totalCents();

    int leafCount();

    Optional<Phase> parent();

    String path();

    java.util.stream.Stream<PlanNode> preOrder();

    PlanNode deepCopy();

    <R> R accept(PlanVisitor<R> visitor);
}
