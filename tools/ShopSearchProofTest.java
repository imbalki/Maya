package app.maya;

public class ShopSearchProofTest {
    static void check(boolean b) { if (!b) throw new AssertionError(); }
    static ShopSearchProof.Facts good() {
        ShopSearchProof.Facts f = new ShopSearchProof.Facts();
        f.pkg = "com.flipkart.android"; f.oldLabel = "mobiles"; f.nodeLabel = "laptops"; f.tapLabel = "laptops"; f.hint = " Laptops ";
        f.typed = f.actual = "phone case";
        f.sameRequest = f.timely = f.sameWindow = f.noOtherAction = f.noTakeover = f.nativeField = f.safeApp = true;
        f.previousNoFields = f.controlValid = f.oneField = f.focused = f.singleLine = f.noPassword = f.emptyBefore = f.noButtonsBefore = true;
        f.sameField = f.oneFieldAfter = f.focusedAfter = f.noButtonsAfter = f.readableAfter = true;
        return f;
    }
    public static void main(String[] args) throws Exception {
        check(ShopSearchProof.allows(good()));
        for (java.lang.reflect.Field field : ShopSearchProof.Facts.class.getDeclaredFields()) {
            if (field.getType() != boolean.class) continue;
            ShopSearchProof.Facts f = good(); field.setBoolean(f, false); check(!ShopSearchProof.allows(f));
        }
        ShopSearchProof.Facts f = good(); f.pkg = "org.example.messages"; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "Ask a question"; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "Seller chat"; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "Write a review"; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "Pay now"; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "item 3"; check(!ShopSearchProof.allows(f));
        f = good(); f.oldLabel = f.nodeLabel = f.tapLabel; check(!ShopSearchProof.allows(f));
        f = good(); f.nodeLabel = f.tapLabel = "laptops"; check(ShopSearchProof.allows(f)); // changed at refresh
        f = good(); f.nodeLabel = f.oldLabel; check(ShopSearchProof.allows(f)); // changed at press
        f = good(); f.nodeLabel = "Ask a question"; check(!ShopSearchProof.allows(f));
        f = good(); f.oldLabel = "item 3"; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "Pay now"; check(!ShopSearchProof.allows(f));
        check(ShopSearchProof.searchEnter(true, false, false));
        check(!ShopSearchProof.searchEnter(false, false, false));
        check(!ShopSearchProof.searchEnter(false, true, true));
        check(ShopSearchProof.searchEnter(false, true, false));
        check(ShopSearchProof.searchEnter(true, true, true));
        check(ShopSearchProof.proofOnly(true, false, true, false));
        check(!ShopSearchProof.proofOnly(true, true, true, false));
        check(!ShopSearchProof.proofOnly(false, false, true, false));
        check(!ShopSearchProof.proofOnly(true, false, true, true));
        f = good(); f.hint = "different"; check(!ShopSearchProof.allows(f));
        f = good(); f.actual = "changed"; check(!ShopSearchProof.allows(f));
        f = good(); f.singleLine = false; check(!ShopSearchProof.allows(f)); // multiline
        f = good(); f.noPassword = false; check(!ShopSearchProof.allows(f));
        f = good(); f.noButtonsBefore = false; check(!ShopSearchProof.allows(f)); // Send beside field
        f = good(); f.noButtonsAfter = false; check(!ShopSearchProof.allows(f));
        f = good(); f.sameField = false; check(!ShopSearchProof.allows(f)); // changed page
        f = good(); f.safeApp = false; check(!ShopSearchProof.allows(f)); // money, messages, strict or rule
        f = good(); f.noOtherAction = false; check(!ShopSearchProof.allows(f));
        f = good(); f.tapLabel = f.hint = "laptops 2"; check(!ShopSearchProof.allows(f));
        System.out.println("ShopSearchProof tests passed");
    }
}
