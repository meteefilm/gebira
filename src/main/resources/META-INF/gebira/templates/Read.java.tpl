{{parentMethods}}{{fileInjection}}    private {{view}} toView({{entity}} row{{childArg}}) {
{{fileSetup}}        var view = new {{view}}({{keyValue}}{{fileValues}});
        return java.util.Objects.requireNonNull(afterRead(row, view), "afterRead returned null");
    }

    /** Per row for both FIND and LIST. Keep database calls out of this hook. */
    protected {{view}} afterRead({{entity}} row, {{view}} view) {
        return view;
    }
