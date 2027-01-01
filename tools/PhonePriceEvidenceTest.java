package app.maya;

public class PhonePriceEvidenceTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        String url = "https://example.test/item", answer = "Example has it for ₹1,234.";
        check(PhonePriceEvidence.supports(url, url, "Product ₹1,234", answer));
        check(!PhonePriceEvidence.supports(null, null, null, answer)); // search only
        check(!PhonePriceEvidence.supports(url, "", "Could not open", answer));
        check(!PhonePriceEvidence.supports(url, url, "Product ₹2,345", answer));
        check(!PhonePriceEvidence.supports(url, url, "Sign in to see ₹1,234", answer));
        check(!PhonePriceEvidence.supports(url, "https://other.test/item", "₹1,234", answer));
        check(!PhonePriceEvidence.supports(url, url, "₹1,234", "Another shop: ₹1,234"));
        check(!PhonePriceEvidence.supports(url, url, "₹1,234", "Example: ₹1,234 and ₹2,345"));
        check(!PhonePriceEvidence.supports(url, url, "₹1,234", "Example: ₹1,234 and 2,345"));
        check(!PhonePriceEvidence.supports(url, url, "$1,234", answer));
        check(PhonePriceEvidence.supports(url, url, "Rs. 1,234", answer));
        System.out.println("PhonePriceEvidence tests passed");
    }
}
