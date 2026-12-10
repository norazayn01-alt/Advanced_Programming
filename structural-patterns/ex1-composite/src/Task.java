import java.util.stream.Stream;

/** The LEAF. */
public class Task extends AbstractPlanNode {
    private long costCents;

    public Task(String name, long costCents) {
        super(name);
        if (costCents < 0) {
            throw new IllegalArgumentException("costCents must be non-negative: " + costCents);
        }
        this.costCents = costCents;
    }

    public long costCents() {
        return costCents;
    }

    public void setCostCents(long costCents) {
        if (costCents < 0) {
            throw new IllegalArgumentException("costCents must be non-negative: " + costCents);
        }
        this.costCents = costCents;
        Phase p = rawParent();
        if (p != null) {
            p.invalidateUpward();
        }
    }

    @Override
    public long totalCents() {
        return costCents;
    }

    @Override
    public int leafCount() {
        return 1;
    }

    @Override
    public Stream<PlanNode> preOrder() {
        return Stream.of(this);
    }

    @Override
    public PlanNode deepCopy() {
        return new Task(name(), costCents);
    }

    @Override
    public <R> R accept(PlanVisitor<R> visitor) {
        return visitor.visitTask(this);
    }
}
