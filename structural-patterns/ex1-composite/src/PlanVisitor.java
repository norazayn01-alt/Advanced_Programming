/** DO NOT MODIFY. */
public interface PlanVisitor<R> {
    R visitTask(Task task);

    R visitPhase(Phase phase);
}
