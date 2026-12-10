import java.util.List;
import java.util.stream.Collectors;

/** Self-checking harness. DO NOT MODIFY. */
public class Main {
    static int failures = 0;

    static Phase sample() {
        Phase design = new Phase("Design").add(new Task("Wireframes", 1000)).add(new Task("Mockups", 2500));
        Phase build = new Phase("Build").add(new Task("Compile", 4000)).add(new Task("Tests", 500));
        return new Phase("Root").add(design).add(build);
    }

    static PlanNode at(Phase root, String path) {
        return root.find(path).orElseThrow(() -> new AssertionError("no node at " + path));
    }

    static List<String> names(PlanNode n) {
        return n.preOrder().map(PlanNode::name).collect(Collectors.toList());
    }

    public static void main(String[] args) {
        System.out.println("== Structure ==");
        check("totals and leaf counts", () -> {
            Phase root = sample();
            eq(8000L, root.totalCents());
            eq(3500L, at(root, "Design").totalCents());
            eq(4, root.leafCount());
            eq(2, at(root, "Build").leafCount());
            eq(1, at(root, "Build/Tests").leafCount());
            eq(2500L, at(root, "Design/Mockups").totalCents());
        });
        check("an empty phase costs 0 and has no leaves", () -> {
            Phase empty = new Phase("Empty");
            eq(0L, empty.totalCents());
            eq(0, empty.leafCount());
        });
        check("parent() and path()", () -> {
            Phase root = sample();
            require(root.parent().isEmpty(), "root must have no parent");
            eq("Root", root.path());
            eq("Root/Build/Compile", at(root, "Build/Compile").path());
            require(at(root, "Build/Compile").parent().get() == at(root, "Build"), "wrong parent");
        });
        check("preOrder visits node first, then children depth-first in insertion order", () ->
            eq(List.of("Root", "Design", "Wireframes", "Mockups", "Build", "Compile", "Tests"), names(sample())));
        check("preOrder of a leaf is just the leaf", () -> eq(List.of("x"), names(new Task("x", 1))));
        check("children() is an ordered, read-only view", () -> {
            Phase root = sample();
            eq(List.of("Design", "Build"), root.children().stream().map(PlanNode::name).collect(Collectors.toList()));
            expect(UnsupportedOperationException.class, () -> root.children().add(new Task("z", 1)));
        });
        check("find: relative paths, misses, descending through a leaf, empty path", () -> {
            Phase root = sample();
            eq("Mockups", at(root, "Design/Mockups").name());
            require(root.find("Design/Nope").isEmpty(), "missing child");
            require(root.find("Build/Compile/Deeper").isEmpty(), "cannot descend through a Task");
            require(root.find("").get() == root, "empty path means the phase itself");
            require(root.find("/Design").isEmpty(), "empty segment is not found");
        });
        check("accept dispatches to the right visitor method", () -> {
            PlanVisitor<String> outline = new PlanVisitor<String>() {
                @Override public String visitTask(Task t) { return t.name() + "=" + t.costCents(); }
                @Override public String visitPhase(Phase p) {
                    return p.name() + p.children().stream().map(c -> c.accept(this)).collect(Collectors.joining(",", "[", "]"));
                }
            };
            eq("Root[Design[Wireframes=1000,Mockups=2500],Build[Compile=4000,Tests=500]]", sample().accept(outline));
        });

        System.out.println("== Validation and tree integrity ==");
        check("names and costs are validated", () -> {
            expect(IllegalArgumentException.class, () -> new Task(" ", 1));
            expect(IllegalArgumentException.class, () -> new Task("a/b", 1));
            expect(IllegalArgumentException.class, () -> new Phase(""));
            expect(IllegalArgumentException.class, () -> new Phase("x/y"));
            expect(IllegalArgumentException.class, () -> new Task("t", -1));
            expect(IllegalArgumentException.class, () -> new Task("t", 1).setCostCents(-5));
        });
        check("add returns the phase itself and rejects bad children", () -> {
            Phase root = sample();
            Phase design = (Phase) at(root, "Design");
            Phase p = new Phase("p");
            require(p.add(new Task("t", 1)) == p, "add must return this");
            expect(NullPointerException.class, () -> root.add(null));
            expect(IllegalArgumentException.class, () -> root.add(root));
            expect(IllegalArgumentException.class, () -> design.add(root));
            expect(IllegalStateException.class, () -> ((Phase) at(root, "Build")).add(at(root, "Design/Wireframes")));
            expect(IllegalArgumentException.class, () -> root.add(new Phase("Design")));
        });
        check("a rejected add leaves the tree untouched", () -> {
            Phase root = sample();
            try { root.add(new Phase("Design")); } catch (IllegalArgumentException expected) { /* ok */ }
            eq(2, root.children().size());
            eq(8000L, root.totalCents());
        });
        check("remove detaches a direct child; non-children are refused", () -> {
            Phase root = sample();
            Phase design = (Phase) at(root, "Design");
            PlanNode wire = at(root, "Design/Wireframes");
            require(!root.remove(wire), "a grandchild is not a direct child");
            require(wire.parent().get() == design, "parent must be unchanged after a refused remove");
            require(design.remove(wire), "remove of a direct child");
            require(wire.parent().isEmpty(), "removed node must be detached");
            eq("Wireframes", wire.path());
            eq(2500L, design.totalCents());
            eq(7000L, root.totalCents());
        });
        check("moving a node between phases updates paths and totals of both", () -> {
            Phase root = sample();
            Phase design = (Phase) at(root, "Design");
            Phase build = (Phase) at(root, "Build");
            PlanNode mockups = at(root, "Design/Mockups");
            design.remove(mockups);
            build.add(mockups);
            eq("Root/Build/Mockups", mockups.path());
            eq(1000L, design.totalCents());
            eq(7000L, build.totalCents());
            eq(8000L, root.totalCents());
        });
        check("deepCopy is detached, equal in shape, and fully independent", () -> {
            Phase root = sample();
            PlanNode design = at(root, "Design");
            root.totalCents();
            Phase copy = (Phase) root.deepCopy();
            require(copy != root && copy.parent().isEmpty(), "copy must be a new detached root");
            eq(names(root), names(copy));
            eq(0, copy.recomputeCount());
            eq(8000L, copy.totalCents());
            eq(1, copy.recomputeCount());
            List<PlanNode> a = root.preOrder().collect(Collectors.toList());
            List<PlanNode> b = copy.preOrder().collect(Collectors.toList());
            for (int i = 0; i < a.size(); i++) require(a.get(i) != b.get(i), "node " + i + " is shared");
            ((Task) at(copy, "Build/Compile")).setCostCents(1);
            eq(8000L, root.totalCents());
            eq(501L, at(copy, "Build").totalCents());
            PlanNode sub = design.deepCopy();
            eq("Design", sub.path());
            require(sub.parent().isEmpty(), "copy of a nested phase is detached");
            Task t = new Task("solo", 9);
            PlanNode tc = t.deepCopy();
            require(tc != t && tc instanceof Task && tc.totalCents() == 9, "leaf copy");
        });

        System.out.println("== Cached totals ==");
        check("totals are computed lazily and only once until something changes", () -> {
            Phase root = sample();
            eq(0, root.recomputeCount());
            root.totalCents();
            root.totalCents();
            root.totalCents();
            eq(1, root.recomputeCount());
            eq(1, ((Phase) at(root, "Design")).recomputeCount());
            eq(1, ((Phase) at(root, "Build")).recomputeCount());
        });
        check("changing a leaf recomputes exactly its ancestors, not its siblings' branches", () -> {
            Phase root = sample();
            root.totalCents();
            ((Task) at(root, "Design/Wireframes")).setCostCents(2000);
            eq(9000L, root.totalCents());
            eq(2, root.recomputeCount());
            eq(2, ((Phase) at(root, "Design")).recomputeCount());
            eq(1, ((Phase) at(root, "Build")).recomputeCount());
            root.totalCents();
            eq(2, root.recomputeCount());
        });
        check("add and remove invalidate the ancestors only", () -> {
            Phase root = sample();
            Phase design = (Phase) at(root, "Design");
            Phase build = (Phase) at(root, "Build");
            root.totalCents();
            Task docs = new Task("Docs", 300);
            build.add(docs);
            eq(8300L, root.totalCents());
            eq(2, root.recomputeCount());
            eq(2, build.recomputeCount());
            eq(1, design.recomputeCount());
            build.remove(docs);
            eq(8000L, root.totalCents());
            eq(3, root.recomputeCount());
            eq(3, build.recomputeCount());
            eq(1, design.recomputeCount());
        });
        check("an already-computed subtree keeps its cache when it is attached elsewhere", () -> {
            Phase root = sample();
            Phase ops = new Phase("Ops").add(new Task("Deploy", 100));
            eq(100L, ops.totalCents());
            root.totalCents();
            root.add(ops);
            eq(8100L, root.totalCents());
            eq(1, ops.recomputeCount());
            eq(2, root.recomputeCount());
        });
        check("a cost change on a detached task is harmless", () -> {
            Task t = new Task("loose", 5);
            t.setCostCents(7);
            eq(7L, t.totalCents());
        });

        System.out.println("== Scale ==");
        check("a chain 20,000 phases deep works on a thread with a 256 KB stack", () -> onSmallStack(() -> {
            Phase cur = new Phase("p0").add(new Task("leaf", 7));
            Phase deepest = cur;
            for (int i = 1; i <= 20_000; i++) {
                Phase next = new Phase("p" + i);
                next.add(cur);
                cur = next;
            }
            Phase root = cur;
            eq(7L, root.totalCents());
            eq(1, root.leafCount());
            eq(20_002L, root.preOrder().count());
            eq(20_001, deepest.path().split("/").length);
            ((Task) deepest.children().get(0)).setCostCents(11);
            eq(11L, root.totalCents());
        }));

        System.out.println();
        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------------------------------
    interface Body { void run() throws Throwable; }

    static void check(String label, Body body) {
        try {
            body.run();
            System.out.println("  PASS  " + label);
        } catch (Throwable t) {
            failures++;
            Throwable root = t;
            while (root.getCause() != null && !(root instanceof AssertionError)) root = root.getCause();
            System.out.println("  FAIL  " + label);
            System.out.println("          -> " + root.getClass().getSimpleName() + ": " + root.getMessage());
        }
    }

    static void onSmallStack(Body body) throws Throwable {
        Throwable[] error = new Throwable[1];
        Thread t = new Thread(null, () -> {
            try { body.run(); } catch (Throwable e) { error[0] = e; }
        }, "small-stack", 256 * 1024);
        t.start();
        t.join();
        if (error[0] != null) throw error[0];
    }

    static void expect(Class<? extends Throwable> type, Body body) throws Throwable {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return;
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }

    static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but was " + actual);
    }

    static void require(boolean c, String m) { if (!c) throw new AssertionError(m); }
}
