package app.maya;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * The hard limit behind "Maya asks before anything risky", for the apps the user puts on it (Settings →
 * App permissions; trusted apps leave asking to the agent). Enforced here, in Maya: before a tap lands on a
 * send / pay / delete / … button (by its text, icon description or id), or text is typed with "submit", the
 * user must have approved it: either through the agent's own confirm call just
 * before (one approval covers one action), or on a card Maya shows right then. The agent can't tap Maya's
 * own bubble or approval card, so it can't approve for the user.
 */
final class Guard {
    /** Words on buttons that send, pay, delete or otherwise can't be taken back, in each of Maya's languages, so every
     * agent asks the same way. Putting something in a basket or cart is not among them: it isn't a payment. */
    private static final Pattern RISKY = Pattern.compile("(?iu)^[^\\p{L}]*(?:(?:proceed|continue|go) to |passer (?:à la|au) |weiter zur |zur )?("
            + "send|post|publish|share now|tweet|reply all|submit|confirm|pay|pay now|buy|buy now|purchase|"
            + "order|place order|checkout|check out|payment|subscribe|transfer|donate|delete|remove(?! (?:all )?filters?$)|erase|uninstall|"
            + "unfriend|block|report|unsubscribe|deactivate|factory reset|reset|sign out|log out|logout|call|"
            + "envoyer|envoi|publier|partager maintenant|répondre à tous|valider|confirmer|payer|acheter|commander|"
            + "passer la commande|passer commande|caisse|s'abonner|virement|transférer|supprimer|effacer|désinstaller|bloquer|signaler|se désabonner|"
            + "désactiver|réinitialiser|se déconnecter|déconnexion|appeler|"
            + "senden|absenden|bezahlen|kaufen|bestellen|löschen|entfernen|kasse|"
            + "enviar|pagar|comprar|eliminar|borrar|inviare|pagare|acquista|elimina|"
            + "invia|pubblica|paga|paga ora|compra|acquista ora|ordina|conferma|rimuovi|cancella|"
            + "disinstalla|blocca|segnala|esci|disconnetti|chiama|abbonati|iscriviti|trasferisci|procedi all'acquisto|"
            + "publicar|confirmar|pedir|realizar pedido|finalizar compra|tramitar pedido|suscribirse|transferir|"
            + "desinstalar|bloquear|denunciar|cerrar sesión|llamar|quitar|"
            + "posten|veröffentlichen|jetzt kaufen|zahlungspflichtig bestellen|abonnieren|überweisen|deinstallieren|"
            + "blockieren|melden|abmelden|anrufen|bestätigen|"
            // Portuguese, Dutch, Polish, Russian, Ukrainian, Turkish, Hindi, Indonesian, Japanese, Korean, Chinese
            + "comprar agora|fazer pedido|excluir|apagar|remover|assinar|inscrever-se|denunciar|sair|ligar|"
            + "verzenden|versturen|verstuur|plaatsen|publiceren|betalen|nu betalen|kopen|nu kopen|bestellen|afrekenen|"
            + "verwijderen|wissen|bevestigen|overmaken|abonneren|blokkeren|"
            + "uitloggen|afmelden|bellen|"
            + "wyślij|opublikuj|zapłać|kup|kup teraz|zamów|kupuję|zamawiam|do kasy|usuń|potwierdź|"
            + "przelej|subskrybuj|odinstaluj|zablokuj|zgłoś|wyloguj|zadzwoń|"
            + "отправить|опубликовать|оплатить|купить|заказать|оформить заказ|в корзину|удалить|"
            + "подтвердить|перевести|подписаться|заблокировать|пожаловаться|выйти|позвонить|"
            + "надіслати|відправити|опублікувати|сплатити|купити|замовити|оформити замовлення|у кошик|"
            + "видалити|підтвердити|переказати|підписатися|заблокувати|поскаржитися|вийти|зателефонувати|"
            + "gönder|paylaş|yayınla|öde|şimdi öde|satın al|hemen al|sipariş ver|siparişi tamamla|sil|"
            + "kaldır|onayla|abone ol|engelle|şikayet et|çıkış yap|"
            // TODO(fluent-speaker-check): Hindi and Tamil words (native and Latin transliteration)
            + "भेजें|भेजो|भेजना|सेंड|सेंड करें|मैसेज भेजें|संदेश भेजें|ईमेल भेजें|जवाब दें|पोस्ट करें|"
            + "भुगतान|भुगतान करें|भुगतान करो|अभी भुगतान करें|पे करें|पेमेंट करें|पेमेंट करो|पैसे भेजें|रुपये भेजें|ट्रांसफर करें|ट्रांसफर करो|"
            + "खरीदें|अभी खरीदें|खरीदना|ऑर्डर करें|आर्डर करें|ऑर्डर दें|ऑर्डर प्लेस करें|चेकआउट|"
            + "हटाएं|हटाएँ|हटाओ|हटा दें|डिलीट|डिलीट करें|डिलीट करो|मिटाएं|मिटाएँ|मिटाओ|अनइंस्टॉल|अनइंस्टॉल करें|"
            + "डेटा साफ़ करें|स्टोरेज साफ़ करें|पुष्टि करें|कॉल करें|"
            + "bhejo|bhejein|bhejna|bhej do|bhej den|send karo|send karein|message bhejo|msg bhejo|sandesh bhejo|email bhejo|mail bhejo|"
            + "bhugtan|bhugtan karein|bhugtan karo|bhugtaan|paise bhejo|paise bhejein|paise bhejna|rupaye bhejo|"
            + "khareedo|khareedein|kharido|kharidein|kharidna|order karo|order karein|order place karo|payment karo|payment karein|pay karo|pay karein|"
            + "hatao|hatayein|hataen|hata do|hata den|delete karo|delete karein|mitao|mitayein|mitaen|mita do|uninstall karo|uninstall karein|data saaf karo|storage saaf karo|"
            + "அனுப்பு|அனுப்புக|அனுப்பவும்|அனுப்புங்கள்|செய்தி அனுப்பு|மின்னஞ்சல் அனுப்பு|பதில் அனுப்பு|"
            + "பணம் செலுத்து|பணம் செலுத்துக|பணம் செலுத்தவும்|செலுத்து|செலுத்துக|செலுத்தவும்|பணம் அனுப்பு|பணம் அனுப்பவும்|"
            + "வாங்கு|வாங்கவும்|இப்போதே வாங்கு|ஆர்டர் செய்|ஆர்டர் செய்யவும்|ஆர்டர் இடு|ஆர்டர் உறுதி|"
            + "நீக்கு|நீக்கவும்|நீக்குக|அழி|அழிக்கவும்|அழிக்க|முழுமையாக நீக்கு|நிரந்தரமாக நீக்கு|நிறுவல் நீக்கு|நிறுவல் நீக்கவும்|தரவை அழி|"
            + "anuppu|anuppavum|anuppungal|anupunga|send pannu|send seyyavum|msg anuppu|message anuppu|seithi anuppu|mail anuppu|email anuppu|"
            + "panam seluthu|panam seluththu|seluthu|seluththu|seluthavum|panam anuppu|panam anuppavum|vaangu|vaangavum|vangu|"
            + "order podu|order sei|order seiyavum|order seiyungal|"
            + "neekku|neekkavum|neekka|azhi|azhikkavum|azhikka|niruval neekku|tharavai azhi|delete pannu|delete seyyavum|uninstall pannu|uninstall seyyavum|"
            // whole phrases that delete or pay without starting with one of the words above
            + "move to trash|move to bin|move to the bin|move to recycle bin|empty trash|empty bin|empty recycle bin|clear data|clear all data|clear storage|erase all data|"
            + "place your order|order now|send money|make payment|(?:slide|swipe) to (?:pay|buy|order|book|confirm|send)|recharge now|complete purchase|complete payment|complete order|"
            + "kirim|bayar|bayar sekarang|beli|beli sekarang|pesan sekarang|buat pesanan|"
            + "hapus|konfirmasi|berlangganan|blokir|laporkan|telepon|"
            + "送信|送信する|投稿|投稿する|支払う|支払い|購入|購入する|今すぐ購入|注文|注文する|注文を確定する|"
            + "削除|削除する|確定|確定する|送金|購読|アンインストール|ブロック|報告|"
            + "ログアウト|発信|"
            + "보내기|전송|게시|결제|결제하기|구매|구매하기|바로 구매|주문|주문하기|"
            + "삭제|삭제하기|송금|이체|구독|구독하기|차단|신고|로그아웃|전화 걸기|"
            + "发送|发布|支付|付款|立即支付|立即付款|购买|立即购买|下单|提交订单|删除|移除|确认|转账|"
            + "订阅|卸载|拉黑|举报|退出登录|拨打|"
            + "إرسال|ارسال|أرسل|دفع|ادفع|شراء|اشتر|حذف|احذف|تأكيد|اتصال|"
            // Vietnamese ("Đăng nhập" is logging in and "Đăng ký" signing up, not posting)
            + "gửi|gửi đi|đăng(?! nhập| ký| xuất)|đăng bài|chia sẻ ngay|thanh toán|thanh toán ngay|mua|mua ngay|mua hàng|đặt hàng|đặt mua|"
            + "xóa|xoá|gỡ|gỡ bỏ|gỡ cài đặt|xác nhận|chuyển tiền|chuyển khoản|đăng ký|"
            + "hủy đăng ký|huỷ đăng ký|chặn|báo cáo|đăng xuất|gọi|gọi điện"
            + ")(?![\\p{L}\\p{M}])");
    /** Of those, the ones that send or post a message, in each of Maya's languages: a notification rule's countdown
     * may approve these (see Triggers), never paying, buying, deleting and the rest. */
    private static final Pattern SEND = Pattern.compile("(?iu)^[^\\p{L}]*("
            + "send|send now|post|publish|share now|tweet|reply|reply all|"
            + "envoyer|envoi|publier|partager maintenant|répondre|répondre à tous|senden|absenden|posten|veröffentlichen|antworten|"
            + "enviar|publicar|responder|inviare|invia|pubblica|rispondi|verzenden|versturen|verstuur|plaatsen|publiceren|"
            + "beantwoorden|wyślij|opublikuj|odpowiedz|отправить|опубликовать|ответить|надіслати|відправити|опублікувати|"
            + "відповісти|gönder|paylaş|yayınla|yanıtla|"
            + "भेजें|भेजो|भेजना|सेंड|सेंड करें|मैसेज भेजें|संदेश भेजें|ईमेल भेजें|पोस्ट करें|जवाब दें|"
            + "bhejo|bhejein|bhejna|bhej do|bhej den|send karo|send karein|message bhejo|msg bhejo|sandesh bhejo|email bhejo|mail bhejo|"
            + "அனுப்பு|அனுப்புக|அனுப்பவும்|அனுப்புங்கள்|செய்தி அனுப்பு|மின்னஞ்சல் அனுப்பு|பதில் அனுப்பு|"
            + "anuppu|anuppavum|anuppungal|anupunga|send pannu|send seyyavum|msg anuppu|message anuppu|seithi anuppu|mail anuppu|email anuppu|"
            + "kirim|balas|送信|送信する|投稿|投稿する|返信|"
            + "보내기|전송|게시|답장|发送|发布|回复|إرسال|ارسال|أرسل|رد|gửi|gửi đi|đăng(?! nhập| ký| xuất)|đăng bài|trả lời"
            + ")(?![\\p{L}\\p{M}])");
    /** Of those, the ones that delete something. "Remove from cart" counts too: a word can't say how much is lost. */
    private static final Pattern DELETE = Pattern.compile("(?iu)^[^\\p{L}]*("
            + "delete|remove(?! (?:all )?filters?$)|erase|uninstall|factory reset|move to trash|move to bin|move to the bin|move to recycle bin|empty trash|empty bin|"
            + "empty recycle bin|clear data|clear all data|clear storage|"
            + "supprimer|effacer|désinstaller|löschen|entfernen|deinstallieren|eliminar|borrar|elimina|rimuovi|cancella|disinstalla|"
            + "desinstalar|quitar|excluir|apagar|remover|verwijderen|wissen|usuń|odinstaluj|удалить|видалити|sil|kaldır|"
            + "हटाएं|हटाएँ|हटाओ|हटा दें|डिलीट|मिटाएं|मिटाएँ|मिटाओ|अनइंस्टॉल|डेटा साफ़ करें|स्टोरेज साफ़ करें|"
            + "hatao|hatayein|hataen|hata do|hata den|mitao|mitayein|mitaen|mita do|data saaf karo|storage saaf karo|"
            + "நீக்கு|நீக்கவும்|நீக்குக|அழி|அழிக்கவும்|அழிக்க|முழுமையாக நீக்கு|நிரந்தரமாக நீக்கு|நிறுவல் நீக்கு|நிறுவல் நீக்கவும்|தரவை அழி|"
            + "neekku|neekkavum|neekka|azhi|azhikkavum|azhikka|niruval neekku|tharavai azhi|"
            + "hapus|削除|削除する|アンインストール|삭제|삭제하기|删除|移除|卸载|حذف|احذف|xóa|xoá|gỡ|gỡ bỏ|gỡ cài đặt"
            + ")(?![\\p{L}\\p{M}])");
    /** Of those, the ones that pay for or order something; not opening a cart or a checkout page, nor "Order history". */
    private static final Pattern PAY = Pattern.compile("(?iu)^[^\\p{L}]*(?:(?:proceed|continue|go) to )?("
            + "pay|buy|purchase|place order|place your order|order now|send money|make payment|(?:slide|swipe) to (?:pay|buy|order|book|confirm|send)|recharge now|"
            + "complete purchase|complete payment|complete order|confirm payment|confirm order|confirm purchase|confirm and pay|confirm & pay|donate|"
            + "(?:order|payment|transfer)(?! (?:history|details?|summary|status|methods?|options?|settings|id|number|tracking|files?))|"
            + "payer|acheter|commander|passer la commande|passer commande|virement|transférer|bezahlen|kaufen|bestellen|jetzt kaufen|"
            + "zahlungspflichtig bestellen|überweisen|pagar|comprar|pedir|realizar pedido|finalizar compra|tramitar pedido|transferir|"
            + "pagare|paga|acquista|compra|ordina|trasferisci|comprar agora|fazer pedido|betalen|nu betalen|kopen|nu kopen|afrekenen|overmaken|"
            + "zapłać|kup|kupuję|zamów|zamawiam|przelej|оплатить|купить|заказать|оформить заказ|перевести|сплатити|купити|замовити|"
            + "оформити замовлення|переказати|öde|şimdi öde|satın al|hemen al|sipariş ver|siparişi tamamla|"
            + "भुगतान|अभी भुगतान करें|पे करें|पेमेंट करें|पेमेंट करो|पैसे भेजें|रुपये भेजें|ट्रांसफर करें|ट्रांसफर करो|"
            + "खरीदें|अभी खरीदें|खरीदना|ऑर्डर करें|आर्डर करें|ऑर्डर दें|ऑर्डर प्लेस करें|"
            + "bhugtan|bhugtaan|paise bhejo|paise bhejein|paise bhejna|rupaye bhejo|khareedo|khareedein|kharido|kharidein|kharidna|"
            + "பணம் செலுத்து|பணம் செலுத்துக|பணம் செலுத்தவும்|செலுத்து|செலுத்துக|செலுத்தவும்|பணம் அனுப்பு|பணம் அனுப்பவும்|"
            + "வாங்கு|வாங்கவும்|இப்போதே வாங்கு|ஆர்டர் செய்|ஆர்டர் செய்யவும்|ஆர்டர் இடு|ஆர்டர் உறுதி|"
            + "panam seluthu|panam seluththu|seluthu|seluththu|seluthavum|panam anuppu|panam anuppavum|vaangu|vaangavum|vangu|"
            + "order podu|order sei|order seiyavum|order seiyungal|"
            + "bayar|bayar sekarang|beli|beli sekarang|pesan sekarang|buat pesanan|支払う|支払い|購入|購入する|今すぐ購入|注文|注文する|注文を確定する|送金|"
            + "결제|결제하기|구매|구매하기|바로 구매|주문|주문하기|송금|이체|支付|付款|立即支付|立即付款|购买|立即购买|下单|提交订单|转账|"
            + "دفع|ادفع|شراء|اشتر|thanh toán|thanh toán ngay|mua|mua ngay|mua hàng|đặt hàng|đặt mua|chuyển tiền|chuyển khoản"
            + ")(?![\\p{L}\\p{M}])");
    /** "Pay ₹1,250 to Corner Shop": a button however long it is, as it names an amount. */
    private static final Pattern PAY_AMOUNT = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:proceed to )?(?:pay|buy|place (?:your )?order)(?![\\p{L}]).{0,30}\\p{Nd}");
    private static final Pattern DELETE_ID = Pattern.compile("(?i)(^|\\s)delete(\\s|$)");
    private static final Pattern PAY_ID = Pattern.compile("(?i)(^|\\s)(pay|buy)(\\s|$)");

    /**
     * The four things that never happen without the user's yes, whatever the app's setting (also on Trust, and with
     * the built-in words off): deleting, paying, sending, and opening an account. Only deleting may be put on "never ask".
     */
    enum Must { DELETE, PAY, SEND, ACCOUNT }

    /** Reply and Reply all: they only open the editor, whose own Send asks. */
    private static final Pattern REPLY = Pattern.compile("(?iu)^[^\\p{L}]*(?:reply|répondre|antworten|responder|rispondi|beantwoorden|odpowiedz|"
            + "ответить|відповісти|yanıtla|जवाब दें|balas|返信(?!する|を送信)|답장(?! ?(?:보내기|전송))|回复|رد|trả lời)(?![\\p{L}\\p{M}])");

    /** Does the label itself send (not only open the editor)? */
    private static boolean sendsNow(String l) {
        return SEND.matcher(l).find() && !REPLY.matcher(l).find();
    }

    /** What two signs of one button say together: paying wins over sending, else the first counts. */
    static Must both(Must a, Must b) {
        return a == null || a == Must.SEND && (b == Must.PAY || b == Must.ACCOUNT) ? b : a;
    }

    /** Which of the three a button with this risky label (see riskyLabel) does, or null. money: in a money app. */
    static Must must(String risky, boolean money) {
        if (risky == null) return null;
        String l = risky.trim();
        String id = l.replaceAll("[-_.:/]+", " "); // (a button known only by its id: "pay-button")
        if (PAY.matcher(l).find() || PAY_ID.matcher(id).find()) return Must.PAY;
        if (DELETE.matcher(l).find() || DELETE_ID.matcher(id).find()) return Must.DELETE;
        if (sendsNow(l) || SEND_ID.matcher(id).find()) return money ? Must.PAY : Must.SEND;
        return null;
    }

    static Must must(android.content.Context c, AccessibilityNodeInfo n) {
        Must m = mustOf(n);
        return m == Must.SEND && moneyApp(c, n.getPackageName()) ? Must.PAY : m;
    }

    private static Must mustOf(AccessibilityNodeInfo n) {
        if (n == null) return null;
        Must m = mandatory(n);
        String l = m == null ? riskyLabel(n) : null;
        return l == null ? m : must(l, false);
    }

    /** What the words on a whole button say, longer ones too ("Delete this conversation permanently"). */
    static Must mustLabel(String label) {
        String l = label == null ? "" : label.trim();
        if (l.length() > 60 && !PAY_AMOUNT.matcher(l).find()) return null; // a text, not a button
        return PAY.matcher(l).find() || PAY_AMOUNT.matcher(l).find() ? Must.PAY : DELETE.matcher(l).find() ? Must.DELETE
                : sendsNow(l) ? Must.SEND : AccountGuard.isSignUpLabel(l) ? Must.ACCOUNT : null;
    }

    private static final Pattern PAY_IN_ID = Pattern.compile("\\b(?:pay|buy|purchase|place order|send money)\\b");
    private static final Pattern DELETE_IN_ID = Pattern.compile("\\b(?:delete|remove|erase|uninstall)\\b(?! (?:all )?filters?\\b)");
    private static final Pattern SEND_IN_ID = Pattern.compile("\\bsend\\b");
    private static final Pattern NOT_IN_ID = Pattern.compile("\\b(?:cancel|undo|close|dismiss|keep|back|no|backspace)\\b");

    /** What a button's id says anywhere in it ("btn_delete_chat", "pay-now"); not when it is the way out ("cancel_delete"). */
    static Must mustId(String label, String id) {
        if (id == null) return null;
        String w = words(id);
        if (NOT_IN_ID.matcher(w).find() || label != null && NOT_IN_ID.matcher(words(label)).lookingAt()) return null;
        return PAY_IN_ID.matcher(w).find() ? Must.PAY : DELETE_IN_ID.matcher(w).find() ? Must.DELETE
                : SEND_IN_ID.matcher(w).find() ? Must.SEND : AccountGuard.isSignUpId(label, id) ? Must.ACCOUNT : null;
    }

    private static String words(String id) {
        if (id == null) return "";
        return id.toLowerCase(Locale.ROOT).replaceAll("[-_./:\\s]+", " ").trim();
    }

    /** The three word lists on the pressed button itself: its own words (or its only child's) and its id. */
    private static Must mandatory(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo b = pressed(n);
        if (!b.isClickable() || b.isEditable() || "link".equals(String.valueOf(b.getExtras().get("AccessibilityNodeInfo.chromeRole")))) return null;
        java.util.List<String> texts = texts(b);
        if (texts.isEmpty()) {
            for (int i = 0; i < Math.min(b.getChildCount(), 6); i++) if (b.getChild(i) != null) texts.addAll(texts(b.getChild(i)));
            if (new java.util.HashSet<>(texts).size() > 1) texts.clear(); // a row, not a button
        }
        Must m = null;
        String said = null;
        for (String t : texts) {
            m = both(m, mustLabel(t));
            if (m != null && said == null) said = t;
        }
        String id = b.getViewIdResourceName();
        id = id == null ? null : id.substring(id.lastIndexOf('/') + 1);
        m = both(m, mustId(texts.isEmpty() ? null : texts.get(0), id));
        return m == Must.DELETE && erasesTyping(n, said == null ? words(id) : said) ? null : m;
    }

    private static java.util.List<String> texts(AccessibilityNodeInfo n) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (CharSequence s : new CharSequence[]{n.getText(), n.getContentDescription(), n.getTooltipText()})
            if (s != null && !s.toString().trim().isEmpty()) out.add(s.toString().trim());
        return out;
    }

    /** The button a touch on n presses, or n. */
    private static AccessibilityNodeInfo pressed(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo b = n;
        for (int i = 0; i < 4 && b != null && !b.isClickable(); i++) b = b.getParent();
        return b == null ? n : b;
    }

    /** May the user put this button on "never ask"? Not one that pays, sends, or opens an account. */
    static boolean skippable(String label) {
        Must m = mustLabel(label);
        return m != Must.PAY && m != Must.SEND && m != Must.ACCOUNT && !MailFlow.isSendLabel(label);
    }

    /** Which of the three an agent's own question (confirm) is about: paying before deleting before sending. */
    static Must mustIn(String text) {
        return says(text, PAY) ? Must.PAY : says(text, DELETE) ? Must.DELETE : says(text, SEND) ? Must.SEND : null;
    }

    /** Does the text name anything a button of that name would ask about? (For AskRules.) */
    static boolean risky(String text) {
        return says(text, RISKY);
    }

    private static final Pattern SLIDER = Pattern.compile("(?iu)^[^\\p{L}]*(?:slide|swipe) to ");

    /** A "Slide to pay" control: a swipe over it does what a tap on a button does. */
    static boolean slider(AccessibilityNodeInfo n) {
        String l = n == null ? null : riskyLabel(n);
        return l != null && SLIDER.matcher(l).find();
    }

    /** What the card is for, for the ways it may be answered (see VoiceAnswers). */
    static MayaCards.Action cardKind(Must m) {
        return m == Must.PAY ? MayaCards.Action.PAYMENT : m == Must.DELETE ? MayaCards.Action.DELETE
                : m == Must.SEND ? MayaCards.Action.MESSAGE : m == Must.ACCOUNT ? MayaCards.Action.COMMAND
                : MayaCards.Action.UNCLEAR;
    }

    /** An app for messages, mail or posts, where Enter in a field can send. */
    static boolean messages(android.content.Context c, String pkg) {
        return HARD_BY_DEFAULT.contains(pkg) && !"com.android.vending".equals(pkg)
                || SendRules.mailApp(pkg)
                || c != null && pkg != null && pkg.equals(KnownApps.usual(c, "sms"));
    }

    /** A send button known only by its id (see RISKY_ID), as riskyLabel words it ("send", "btn send", "send button"). */
    private static final Pattern SEND_ID = Pattern.compile("(?i)(^|\\s)(send|sendbutton|post)(\\s|$)");
    /** Resource ids of send buttons that only have an icon (e.g. WhatsApp's "send"). */
    private static final Pattern RISKY_ID = Pattern.compile("(?i)[:/_](send|send_button|sendbutton|btn_send|delete|pay|buy|post|submit)\\b");
    // long enough for a slow multi-step task between the plan's approval and its risky tap
    private static final long APPROVAL_VALID_MS = 600_000;
    private static boolean approvedSendOnly;
    /** How long an approval waits for its action: the agent asks just before it acts, so minutes later it is stale. */
    private static final long APPROVAL_USE_MS = 300_000;

    private static long approvedAt, planAt;
    /** The pending approval came from a rule's countdown, not from the user: it covers sending only. */
    private static boolean approvedAuto;
    /** The last approved confirm's text: the plan the user OK'd, for the smart reviewer. */
    private static String plan;
    /**
     * The chat whose confirm the approval and the plan were (null: a session outside Maya): they cover that chat's
     * actions only, never another agent's, least of all a notification rule's run for someone else's message.
     */
    private static String approvedFor, planFor;
    /** The run the pending approval was given to (McpServer.CALLER_RUN): the chat's next run has to ask again. */
    private static String approvedRun;
    /** What the pending approval's confirm said: a message whose text is known must be that one (see takeApproval). */
    private static String approvedText;
    /** After confirm for a send: this job's next press in this package gets a send card. Map by job id. */
    private static final class SendMark {
        final String pkg, who, run;
        SendMark(String pkg, String who, String run) {
            this.pkg = pkg;
            this.who = who;
            this.run = run;
        }
    }
    private static final java.util.Map<String, SendMark> pendingSend = new java.util.concurrent.ConcurrentHashMap<>();

    /** Apps that start on "hard limit": messaging, email, social, calls, shopping, payments, banking. */
    private static final java.util.Set<String> HARD_BY_DEFAULT = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.whatsapp", "com.whatsapp.w4b", "com.google.android.apps.messaging", "com.samsung.android.messaging",
            "com.android.mms", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
            "com.facebook.katana", "com.instagram.android", "com.snapchat.android", "com.twitter.android",
            "com.zhiliaoapp.musically", "com.linkedin.android", "com.discord", "com.Slack", "com.viber.voip",
            "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail",
            "com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.oneplus.dialer",
            "com.android.vending"));
    private static final Pattern HARD_NAME = Pattern.compile(
            "(?i)((?<![a-z0-9])(?:bank|banking|pay|wallet|finance|credit|crypto|trading|broker)(?![a-z0-9])|"
                    + "(?<![a-z0-9])(?:upi|wise|transferwise|zelle|remitly|western\\s*union|westernunion|"
                    + "moneygram|worldremit|skrill|neteller|klarna|affirm|chime|n26|robinhood|zerodha|"
                    + "groww|upstox|plaid|bharatpe|mobikwik|freecharge|venmo|cash\\s*app|cashapp|stripe|"
                    + "paisa|payoneer|paypal|paytm|googlepay|gpay|phonepe|bhim|mybank|"
                    + "axisbank|yesbank|canarabank|indianbank|usbank|bankofbaroda|bankofindia|unionbank|"
                    + "idfcfirst|idfcfirstbank|indusind|indusindbank|federalbank|pnb|barclays|hsbc|"
                    + "citibank|capitalone|"
                    + "(?:hdfc|icici|sbi|kotak)(?:bank)?|chase|wells\\s*fargo|wellsfargo|revolut|monzo|starling|"
                    + "coinbase|binance|kraken)(?![a-z0-9]))");
    private static final Pattern MONEY_TOPIC = Pattern.compile(
            "(?iu)\\b(?:account\\s+balance|available\\s+balance|check\\s+(?:your\\s+)?balance|"
                    + "send\\s+money|transfer\\s+money|money\\s+transfer|wire\\s+transfer|bank\\s+transfer|"
                    + "international\\s+transfer|remit\\s+money|"
                    + "net\\s*banking|internet\\s+banking|online\\s+banking|mobile\\s+banking|"
                    + "checking\\s+account|savings\\s+account|routing\\s+number|iban|ifsc|swift\\s+code|upi\\s+pin)\\b");

    static boolean moneyName(String name) {
        return name != null && !name.isEmpty() && HARD_NAME.matcher(name).find();
    }

    static boolean moneyTopic(String text) {
        return text != null && !text.isEmpty() && MONEY_TOPIC.matcher(text).find();
    }

    // ------------------------------------------------------------------ the user's button lists

    /** A rule: a button label, in one app (pkg) or in all apps (pkg null). dir: "on"/"off"/"" for this setting.
     *  control and screen identify the exact setting control and screen so Always for one switch cannot cover another. */
    static final class Rule {
        final String label, pkg, app, dir, control, screen;

        Rule(String label, String pkg, String app) {
            this(label, pkg, app, "", "", "");
        }

        Rule(String label, String pkg, String app, String dir) {
            this(label, pkg, app, dir, "", "");
        }

        Rule(String label, String pkg, String app, String dir, String control, String screen) {
            this.label = label;
            this.pkg = pkg;
            this.app = app;
            this.dir = dir == null ? "" : dir;
            this.control = norm(control);
            this.screen = norm(screen);
        }

        org.json.JSONObject json() throws org.json.JSONException {
            org.json.JSONObject o = new org.json.JSONObject().put("label", label).put("pkg", pkg == null ? "" : pkg)
                    .put("app", app == null ? "" : app).put("dir", dir == null ? "" : dir);
            if (!control.isEmpty()) o.put("control", control);
            if (!screen.isEmpty()) o.put("screen", screen);
            return o;
        }

        static Rule of(org.json.JSONObject o) {
            String pkg = o.optString("pkg");
            return new Rule(o.optString("label"), pkg.isEmpty() ? null : pkg, o.optString("app"),
                    o.optString("dir"), o.optString("control"), o.optString("screen"));
        }

        String describe() {
            String who = pkg == null ? MayaApp.str(R.string.guard_rule_all_apps, label)
                    : label + " · " + (app == null || app.isEmpty() ? pkg : app);
            return dir == null || dir.isEmpty() ? who : who + " · " + dir;
        }
    }

    /**
     * An ordinary Guard card: not paying, ordering, sending, deleting or a security setting.
     * named: the setting, page, control, screen and direction are known, so Always / Never / Only-while can be kept.
     */
    static final class Choice {
        final String label, pkg, app, dir, request, control, screen;
        final Boolean checked;
        final boolean named;

        Choice(String label, String pkg, String app, String dir, String request, Boolean checked) {
            this(label, pkg, app, dir, request, checked, "", "", false);
        }

        Choice(String label, String pkg, String app, String dir, String request, Boolean checked,
               String control, String screen) {
            this(label, pkg, app, dir, request, checked, control, screen, true);
        }

        private Choice(String label, String pkg, String app, String dir, String request, Boolean checked,
                       String control, String screen, boolean requireScope) {
            this.label = ordinaryName(label);
            this.pkg = pkg;
            this.app = app;
            this.dir = dir == null ? "" : dir;
            this.request = request;
            this.checked = checked;
            this.control = norm(control);
            this.screen = norm(screen);
            this.named = namedOrdinary(this.label, pkg)
                    && (!requireScope || !settingsNamed(pkg) || (!this.control.isEmpty() && !this.screen.isEmpty()));
        }

        String key() {
            return control.isEmpty() && screen.isEmpty()
                    ? thingKey(label, pkg, dir)
                    : thingKey(label, pkg, dir, control, screen);
        }
    }

    /** In memory until Maya is closed or the phone restarts. */
    private static final CopyOnWriteArrayList<String> SESSION = new CopyOnWriteArrayList<>();

    static boolean ordinary(Must must, boolean send, String kind) {
        if (must == Must.PAY || must == Must.SEND || must == Must.DELETE || must == Must.ACCOUNT) return false;
        if (send) return false;
        return kind == null || kind.isEmpty();
    }

    /** Always, Only-while-using and Never are stored only from a tap on Maya's card. */
    static boolean ownerTap(CardAnswer.Origin origin) {
        return origin == CardAnswer.Origin.TAP;
    }

    static boolean namedOrdinary(String label, String pkg) {
        if (label == null || label.trim().isEmpty()) return false;
        if ("this".equalsIgnoreCase(label.trim())) return false;
        if (pkg == null || pkg.trim().isEmpty()) return false;
        return ORDINARY.matcher(ordinaryName(label).trim()).matches();
    }

    /**
     * The name stored for Always / Never / Only-while. Settings' media-volume slider is Volume, so one
     * Always covers the media tool and that slider.
     */
    static String ordinaryName(String label) {
        if (label == null) return null;
        String t = label.trim();
        return t.equalsIgnoreCase("media volume") ? "Volume" : t;
    }

    /** The way this press would take a switch: on, off, or unknown. */
    static String pressDir(Boolean checked) {
        if (checked == null) return "";
        return checked ? "off" : "on";
    }

    static Boolean switchChecked(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo sw = switchNode(n);
        return sw == null ? null : sw.isChecked();
    }

    static String thingKey(String label, String pkg, String dir) {
        return norm(label) + "\n" + (pkg == null ? "" : pkg) + "\n" + (dir == null ? "" : dir);
    }

    static String thingKey(String label, String pkg, String dir, String control, String screen) {
        return thingKey(label, pkg, dir) + "\n" + norm(control) + "\n" + norm(screen);
    }

    /** Pure-Java control key for a phone setting: view id + class name (empty when neither is known). */
    static String controlKey(String viewId, String cls) {
        String id = norm(viewId), c = norm(cls);
        if (id.isEmpty() && c.isEmpty()) return "";
        return id + "|" + c;
    }

    /** Control identity for a tapped settings node (preferring its switch node if present). */
    static String controlId(AccessibilityNodeInfo n) {
        if (n == null) return "";
        AccessibilityNodeInfo sw = switchNode(n);
        AccessibilityNodeInfo c = sw != null ? sw : n;
        String viewId = c.getViewIdResourceName();
        if ((viewId == null || viewId.trim().isEmpty()) && c != n) viewId = n.getViewIdResourceName();
        return controlKey(viewId, str(c.getClassName()));
    }

    /** Generic Settings container activities that host many distinct screens under one Activity class. */
    private static boolean genericSettingsActivity(String act) {
        if (act == null) return false;
        String a = act.toLowerCase(Locale.ROOT);
        return a.endsWith(".subsettings") || a.endsWith("$subsettings")
                || a.endsWith(".settingsactivity") || a.endsWith(".settingshomepageactivity")
                || a.endsWith(".settings");
    }

    /** Pure-Java screen key for a phone setting: activity + page/pane title. Generic containers need a page title. */
    static String screenKey(String activity, String paneTitle) {
        String act = norm(activity), page = norm(paneTitle);
        if (act.isEmpty() && page.isEmpty()) return "";
        if (page.isEmpty() && genericSettingsActivity(act)) return "";
        return act + "|" + page;
    }

    /** Screen identity for a tapped settings node: foreground activity + pane/toolbar title. */
    static String screenId(AccessibilityNodeInfo n, String activity) {
        String page = paneTitleOf(n);
        return screenKey(activity, page);
    }

    private static String paneTitleOf(AccessibilityNodeInfo n) {
        if (n == null) return "";
        AccessibilityNodeInfo cur = n, root = n;
        for (int i = 0; cur != null && i < 40; i++, cur = cur.getParent()) {
            CharSequence p = cur.getPaneTitle();
            if (p != null && !p.toString().trim().isEmpty()) return p.toString().trim();
            root = cur;
        }
        return toolbarTitle(root, new int[]{80});
    }

    private static String toolbarTitle(AccessibilityNodeInfo n, int[] left) {
        if (n == null || left[0]-- <= 0 || !n.isVisibleToUser()) return "";
        String id = idTail(n.getViewIdResourceName());
        String cls = str(n.getClassName());
        boolean bar = id.contains("toolbar") || id.contains("action_bar") || id.contains("collapsing")
                || (cls != null && cls.toLowerCase(Locale.ROOT).contains("toolbar"));
        if (bar) {
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo ch = n.getChild(i);
                if (ch == null || ch.isClickable()) continue;
                CharSequence t = ch.getText();
                if (t != null && !t.toString().trim().isEmpty()) return t.toString().trim();
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            String found = toolbarTitle(n.getChild(i), left);
            if (!found.isEmpty()) return found;
        }
        return "";
    }

    static void keepWhileUsing(String key) {
        if (key == null || key.isEmpty()) return;
        if (!SESSION.contains(key)) SESSION.add(key);
    }

    static boolean sessionAllows(String key) {
        return key != null && SESSION.contains(key);
    }

    static void clearSession() {
        SESSION.clear();
    }

    static boolean ruleMatches(Rule r, String label, String pkg, String dir) {
        if (r == null || label == null) return false;
        if (r.pkg != null && !r.pkg.equals(pkg)) return false;
        String x = norm(r.label), l = norm(ordinaryName(label));
        if (x.isEmpty() || !l.equals(x)) return false;
        return dirMatch(r.dir, dir);
    }

    /**
     * Settings-scoped match: for a phone setting, Always requires a harmless setting plus exact control and screen.
     * Old saved entries that lack control or screen do not match and simply ask once more.
     */
    static boolean ruleMatches(Rule r, String label, String pkg, String dir, String control, String screen) {
        if (!ruleMatches(r, label, pkg, dir)) return false;
        if (settingsNamed(pkg)) {
            if (!namedOrdinary(label, pkg)) return false;
            String rc = norm(r.control), rs = norm(r.screen);
            String wc = norm(control), ws = norm(screen);
            if (rc.isEmpty() || rs.isEmpty() || wc.isEmpty() || ws.isEmpty()) return false;
            return rc.equals(wc) && rs.equals(ws);
        }
        return true;
    }

    /** May a rule for this label in this app be put on Always ("allow")? Phone settings allow only harmless ones. */
    static boolean skippable(String label, String pkg) {
        if (!skippable(label)) return false;
        if (settingsNamed(pkg)) return namedOrdinary(label, pkg);
        return true;
    }

    /** An older Always/Never with no direction still matches any; a stored direction matches only that way. */
    static boolean dirMatch(String ruleDir, String want) {
        String r = ruleDir == null ? "" : ruleDir;
        String w = want == null ? "" : want;
        if (r.isEmpty()) return true;
        return r.equals(w);
    }

    static boolean neverApplies(String request, String label, Boolean checked, java.util.List<Rule> never,
                                String pkg, String dir) {
        if (never == null || never.isEmpty()) return false;
        if (!namedOrdinary(label, pkg)) return false;
        if (askedOrdinary(request, label, checked)) return false;
        for (Rule r : never) if (ruleMatches(r, label, pkg, dir)) return true;
        return false;
    }

    static boolean neverApplies(android.content.Context c, String request, String label, Boolean checked,
                                String pkg, String dir) {
        return neverApplies(request, label, checked, rules(c, "never"), pkg, dir);
    }

    static void keepAlways(android.content.Context c, String label, String pkg, String app, String dir) {
        String name = ordinaryName(label);
        if (!namedOrdinary(name, pkg)) return;
        addRule(c, "allow", new Rule(name, pkg, app, dir));
    }

    static void keepAlways(android.content.Context c, String label, String pkg, String app, String dir,
                           String control, String screen) {
        String name = ordinaryName(label);
        if (!namedOrdinary(name, pkg)) return;
        String cc = norm(control), ss = norm(screen);
        if (settingsNamed(pkg) && (cc.isEmpty() || ss.isEmpty())) return;
        addRule(c, "allow", new Rule(name, pkg, app, dir, cc, ss));
    }

    static void keepNever(android.content.Context c, String label, String pkg, String app, String dir) {
        String name = ordinaryName(label);
        if (!namedOrdinary(name, pkg)) return;
        addRule(c, "never", new Rule(name, pkg, app, dir));
    }

    private static boolean sameThing(Rule a, Rule b) {
        return norm(a.label).equals(norm(b.label)) && java.util.Objects.equals(a.pkg, b.pkg)
                && dirEq(a.dir, b.dir) && dirEq(a.control, b.control) && dirEq(a.screen, b.screen);
    }

    private static boolean legacyDuplicate(Rule existing, Rule replacement) {
        if (replacement.control.isEmpty() || replacement.screen.isEmpty()) return false;
        if (!existing.control.isEmpty() && !existing.screen.isEmpty()) return false;
        return norm(existing.label).equals(norm(replacement.label))
                && java.util.Objects.equals(existing.pkg, replacement.pkg)
                && dirEq(existing.dir, replacement.dir);
    }

    private static boolean dirEq(String a, String b) {
        String x = a == null ? "" : a, y = b == null ? "" : b;
        return x.equals(y);
    }

    /** Never-do is not for paying, sending, deleting or opening an account: those keep asking every time. */
    private static boolean neverSkippable(String label) {
        Must m = mustLabel(label);
        return m != Must.PAY && m != Must.SEND && m != Must.DELETE && m != Must.ACCOUNT && !MailFlow.isSendLabel(label);
    }

    /** "allow" (never ask), "ask" (always ask), "never" (do not do it), or "seen" (buttons the agent tapped, newest first). */
    static java.util.List<Rule> rules(android.content.Context c, String list) {
        java.util.List<Rule> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(Prefs.guardList(c, list));
            for (int i = 0; i < a.length(); i++) {
                Rule r = Rule.of(a.getJSONObject(i));
                if ("allow".equals(list) && !skippable(r.label, r.pkg)) continue; // (an older "never ask" for Send, Pay or non-harmless setting)
                if ("never".equals(list) && !neverSkippable(r.label)) continue;
                out.add(r);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static void saveRules(android.content.Context c, String list, java.util.List<Rule> rules) {
        org.json.JSONArray a = new org.json.JSONArray();
        try {
            for (Rule r : rules) a.put(r.json());
        } catch (Exception ignored) {
        }
        Prefs.setGuardList(c, list, a.toString());
    }

    static void addRule(android.content.Context c, String list, Rule r) {
        if ("allow".equals(list) && !skippable(r.label, r.pkg)) return;
        if ("never".equals(list) && !neverSkippable(r.label)) return;
        java.util.List<Rule> rules = rules(c, list);
        for (java.util.Iterator<Rule> it = rules.iterator(); it.hasNext(); ) {
            Rule cur = it.next();
            if (sameThing(cur, r) || ("allow".equals(list) && legacyDuplicate(cur, r))) it.remove();
        }
        rules.add(0, r);
        saveRules(c, list, rules);
        // this setting on this page and direction is on one list at most
        for (String other : new String[]{"allow", "ask", "never"}) {
            if (other.equals(list) || "seen".equals(list)) continue;
            java.util.List<Rule> o = rules(c, other);
            boolean changed = false;
            for (java.util.Iterator<Rule> it = o.iterator(); it.hasNext(); ) {
                if (sameThing(it.next(), r)) {
                    it.remove();
                    changed = true;
                }
            }
            if (changed) saveRules(c, other, o);
        }
    }

    /** Remember a button the agent tapped, for the lists' suggestions. Never stores email addresses. */
    static void remember(android.content.Context c, String label, String pkg, String app) {
        if (label == null || pkg == null) return;
        if (AccountGuard.extractEmail(label) != null) return;
        java.util.List<Rule> seen = rules(c, "seen");
        for (java.util.Iterator<Rule> it = seen.iterator(); it.hasNext(); ) {
            Rule x = it.next();
            if (norm(x.label).equals(norm(label)) && pkg.equals(x.pkg)) it.remove();
        }
        seen.add(0, new Rule(label, pkg, app));
        while (seen.size() > 150) seen.remove(seen.size() - 1);
        saveRules(c, "seen", seen);
    }

    /** Is this button on the list, for this app or all apps? */
    static boolean listed(android.content.Context c, String list, String label, String pkg) {
        return listed(c, list, label, pkg, null);
    }

    static boolean listed(android.content.Context c, String list, String label, String pkg, String dir) {
        if (label == null) return false;
        if (dir != null && !namedOrdinary(label, pkg)) return false;
        for (Rule r : rules(c, list)) {
            if (ruleMatches(r, label, pkg, dir)) return true;
        }
        return false;
    }

    static boolean listed(android.content.Context c, String list, String label, String pkg, String dir,
                          String control, String screen) {
        if (label == null) return false;
        if (dir != null && !namedOrdinary(label, pkg)) return false;
        if ("allow".equals(list) && settingsNamed(pkg) && !namedOrdinary(label, pkg)) return false;
        for (Rule r : rules(c, list)) {
            if (ruleMatches(r, label, pkg, dir, control, screen)) return true;
        }
        return false;
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Labels that say nothing about what a button does (web form buttons are often just "Submit"). */
    private static final Pattern GENERIC = Pattern.compile("(?i)submit|button|btn|input|ok|go|enter|envoyer|absenden|enviar|invia");

    /** A short name for what a tap would press. A generic one ("Submit") is replaced by the button's id
     * ("add-to-cart-button" → "add to cart") or the visible text next to it, so the card says what it does. */
    static String buttonLabel(AccessibilityNodeInfo n) {
        if (n == null) return null; // nothing under a tap's point (a screen changing)
        String l = rawButtonLabel(n);
        if (l != null && !GENERIC.matcher(l.trim()).matches()) return l;
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++) {
            String id = cur.getViewIdResourceName();
            if (id != null) {
                String w = id.substring(id.lastIndexOf('/') + 1).replaceAll("[-_.]+", " ")
                        .replaceAll("(?i)\\b(submit|button|btn|input)\\b", " ").trim().replaceAll("\\s+", " ");
                if (w.matches("[\\p{L} ]{3,}") && !w.contains("autoid")) return w; // not generated ids ("a-autoid-3")
            }
            if (cur.isClickable()) break;
            cur = cur.getParent();
        }
        AccessibilityNodeInfo p = n.getParent(); // the visible text beside it (a form button and its label)
        for (int up = 0; p != null && up < 2; up++, p = p.getParent()) {
            for (int c = 0; c < Math.min(p.getChildCount(), 8); c++) {
                AccessibilityNodeInfo ch = p.getChild(c);
                if (ch == null || ch.isClickable() || ch.equals(n)) continue; // another button ("Preview" beside "Submit") isn't its label
                String h = shortLabel(ch);
                if (h != null && !GENERIC.matcher(h).matches()) return h;
            }
        }
        return l;
    }

    private static String rawButtonLabel(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++) {
            String l = shortLabel(cur);
            if (l != null) return l;
            if (cur.isClickable()) {
                for (int c = 0; c < Math.min(cur.getChildCount(), 6); c++) {
                    AccessibilityNodeInfo ch = cur.getChild(c);
                    String h = ch == null ? null : shortLabel(ch);
                    if (h != null) return h;
                }
                String id = cur.getViewIdResourceName();
                if (id != null) return id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
                break;
            }
            cur = cur.getParent();
        }
        return null;
    }

    private static String shortLabel(AccessibilityNodeInfo n) {
        if (n == null || n.isPassword()) return null;
        CharSequence[] srcs = n.isEditable()
                ? new CharSequence[]{n.isShowingHintText() ? n.getText() : n.getHintText(), n.getContentDescription()}
                : new CharSequence[]{n.getText(), n.getContentDescription()};
        for (CharSequence cs : srcs) {
            if (cs == null) continue;
            String s = cs.toString().trim().replaceAll("\\s+", " ");
            if (s.isEmpty()) continue;
            return s.length() > 40 ? s.substring(0, 40) + "…" : s;
        }
        return null;
    }

    /** "hard": Maya enforces approval in this app; "smart": the lists, then a reviewer AI for every tap;
     *  "trust": the agent works on its own, without asking. */
    static String mode(android.content.Context c, String pkg, CharSequence label) {
        return modeWhy(c, pkg, label)[0];
    }

    /** {mode, why}: the user's choice, or the suggestion and its reason. */
    static String[] modeWhy(android.content.Context c, String pkg, CharSequence label) {
        if (pkg == null) return new String[]{"trust", ""};
        String set = Prefs.appSafety(c, pkg);
        if (set != null) return new String[]{set, c.getString(R.string.guard_why_choice)};
        if (HARD_BY_DEFAULT.contains(pkg) || SendRules.mailApp(pkg)) return new String[]{"hard", c.getString(R.string.guard_why_category)};
        // Settings, permission screens, installers and stores never start on Trust, whatever the first-setup choice
        if (NEVER_ALLOWED.matcher(pkg).find()) return new String[]{"hard", c.getString(R.string.guard_why_category)};
        java.util.regex.Matcher m = HARD_NAME.matcher(pkg);
        if (m.find()) return new String[]{"hard", c.getString(R.string.guard_why_name, m.group(1))};
        if (label != null && (m = HARD_NAME.matcher(label)).find()) return new String[]{"hard", c.getString(R.string.guard_why_name, m.group(1))};
        try {
            android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.category == android.content.pm.ApplicationInfo.CATEGORY_SOCIAL) return new String[]{"hard", c.getString(R.string.guard_why_social)};
            if (label == null) {
                CharSequence l = c.getPackageManager().getApplicationLabel(ai);
                if (l != null && (m = HARD_NAME.matcher(l)).find()) return new String[]{"hard", c.getString(R.string.guard_why_name, m.group(1))};
            }
        } catch (Exception ignored) {
        }
        // the rest follow the first-setup choice: work on its own, or ask first
        return Prefs.autonomousDefault(c) ? new String[]{"trust", c.getString(R.string.guard_why_suggested)}
                : new String[]{"hard", c.getString(R.string.guard_why_setup)};
    }

    private Guard() {
    }

    /** "Search" at the start of a field's hint or name, in Maya's languages (CJK puts it at either end). */
    private static final java.util.regex.Pattern SEARCH_WORD = java.util.regex.Pattern.compile(
            "^(search|suche|suchen|recherche|rechercher|buscar|pesquisar|cerca|zoeken|szukaj|поиск|найти|пошук|"
                    + "arama|telusuri|tìm kiếm|खोजें|بحث)\\b|^(検索|搜索|搜尋|검색)|(検索|搜索|搜尋|검색)$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    /** "search" as a word of a view id: search_box, rs_search_src_text, searchBar; not research_note. */
    private static final java.util.regex.Pattern SEARCH_ID = java.util.regex.Pattern.compile("(^|[^a-z])search");

    /**
     * A field that searches, so Enter in it looks something up and sends nothing to anyone: no password, and it says
     * so itself, by its class (a search view's field), by "search" as a word of its id, or, for a one-line field, by
     * a hint or name that begins with the word ("Search Amazon", not "Message #job-search"). The caller leaves out
     * browsers' address bars, which say "search" and go anywhere (see Tools.typeText). Kept narrow: a field wrongly
     * taken for a search box loses the card before a message goes out.
     */
    static boolean searchField(android.view.accessibility.AccessibilityNodeInfo n) {
        if (n == null || n.isPassword()) return false;
        String cls = String.valueOf(n.getClassName());
        String raw = n.getViewIdResourceName();
        raw = raw == null ? "" : raw.substring(raw.indexOf('/') + 1);
        String id = raw.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT); // searchBar: search_bar
        if (id.contains("url") || id.contains("address")) return false; // an address bar, whatever else it says
        CharSequence hint = n.getHintText(), desc = n.getContentDescription();
        if (SignInGuard.isPasswordFieldHint(hint == null ? "" : hint.toString(),
                desc == null ? "" : desc.toString(), raw)) return false;
        boolean word = !n.isMultiLine() && (SEARCH_WORD.matcher(hint == null ? "" : hint.toString().trim()).find()
                || SEARCH_WORD.matcher(desc == null ? "" : desc.toString().trim()).find());
        boolean search = cls.contains("Search") || SEARCH_ID.matcher(id).find() || word || (!n.isMultiLine() && searchInside(n));
        // off unless the phone's owner turns it on (adb shell setprop log.tag.MayaField DEBUG): how a field describes
        // itself, to see why one was or wasn't taken for a search. Never its text, hint or name
        if (android.util.Log.isLoggable("MayaField", android.util.Log.DEBUG)) {
            android.util.Log.d("MayaField", "search=" + search + " class=" + cls + " id=" + id + " multiline="
                    + n.isMultiLine() + " word=" + word + " pkg=" + n.getPackageName());
        }
        return search;
    }

    /** The same for a web page's field. Google's own is a box of several lines that is named "Search". */
    static boolean pageSearch(android.view.accessibility.AccessibilityNodeInfo n) {
        if (searchField(n)) return true;
        if (n == null || n.isPassword()) return false;
        String hint = n.getHintText() == null ? "" : n.getHintText().toString();
        String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString();
        if (SignInGuard.isPasswordFieldHint(hint, desc, n.getViewIdResourceName())) return false;
        for (CharSequence s : new CharSequence[]{n.getHintText(), n.getContentDescription()}) {
            if (s != null && SEARCH_WORD.matcher(s.toString().trim()).find()) return true;
        }
        return false;
    }

    /** Is a Send, Order, Pay or Delete button right by this field, in the same small part of the page? Enter could press it. */
    static boolean sendsBeside(android.view.accessibility.AccessibilityNodeInfo n) {
        android.graphics.Rect r = new android.graphics.Rect();
        int most = android.content.res.Resources.getSystem().getDisplayMetrics().heightPixels * 2 / 5;
        android.view.accessibility.AccessibilityNodeInfo around = n;
        for (int i = 0; i < 6; i++) {
            android.view.accessibility.AccessibilityNodeInfo p = around.getParent();
            if (p == null) break;
            p.getBoundsInScreen(r);
            if (r.height() > most) break;
            around = p;
        }
        return riskyIn(around, new int[]{200});
    }

    /** Would pressing this ask first, by any of the rules (a long label counts too)? */
    static boolean careful(AccessibilityNodeInfo n) {
        return riskyLabel(n) != null || mustOf(n) != null;
    }

    private static boolean riskyIn(android.view.accessibility.AccessibilityNodeInfo n, int[] left) {
        if (n == null || left[0]-- <= 0) return false;
        if (n.isClickable() && !n.isEditable() && careful(n)) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (riskyIn(n.getChild(i), left)) return true;
        return false;
    }

    /**
     * Does Enter here only search? now: the field reads as a search after typing; was: it did before, when its hint was
     * still there; guarded: a messaging or money app, where only what it reads as now counts.
     */
    static boolean searchEnter(boolean was, boolean now, boolean guarded) {
        return now || was && !guarded;
    }

    /**
     * A shop can rotate its search box's placeholder and leave it blank in between. What it said counts for this long,
     * on the same page only.
     */
    static final long BOX_MS = 10_000;
    private static String searchBox, searchPage;
    private static long searchBoxAt;

    /**
     * A web field was read. box: its app, window and place; page: the page's title and address (null: can't be told);
     * says: it reads as a search, something else, or nothing (blank).
     */
    static synchronized void sawBox(String box, String page, Boolean says, long now) {
        if (searchPage != null && !searchPage.equals(page)) searchBox = searchPage = null; // another page
        if (says == null) return; // (blank: what it said before stands)
        if (says && page != null) {
            searchBox = box;
            searchPage = page;
            searchBoxAt = now;
        } else if (box.equals(searchBox)) searchBox = searchPage = null;
    }

    static synchronized boolean wasSearchBox(String box, String page, long now) {
        if (page == null || !page.equals(searchPage)) searchBox = searchPage = null;
        return box.equals(searchBox) && now - searchBoxAt <= BOX_MS;
    }

    /** As sendsBeside, and a button that only says "Reply" too: by a box known only from before, that is enough to ask. */
    static boolean repliesBeside(android.view.accessibility.AccessibilityNodeInfo n) {
        android.view.accessibility.AccessibilityNodeInfo around = n;
        for (int i = 0; i < 3 && around.getParent() != null; i++) around = around.getParent();
        return sendWordIn(around, new int[]{200});
    }

    private static boolean sendWordIn(android.view.accessibility.AccessibilityNodeInfo n, int[] left) {
        if (n == null || left[0]-- <= 0) return false;
        if (n.isClickable() && !n.isEditable() && (sendWord(n.getText()) || sendWord(n.getContentDescription()))) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (sendWordIn(n.getChild(i), left)) return true;
        return false;
    }

    static boolean sendWord(CharSequence label) {
        return label != null && label.length() <= 30 && SEND.matcher(label.toString().trim()).find();
    }

    /**
     * A Compose search bar: the field has no id and, once it holds text, no hint; what it is sits on a node inside
     * it that covers the field and is named "Search" (F-Droid's). An icon in a corner of a message box
     * ("Search GIFs") doesn't cover the field, so it doesn't count.
     */
    private static boolean searchInside(android.view.accessibility.AccessibilityNodeInfo n) {
        android.graphics.Rect field = new android.graphics.Rect(), part = new android.graphics.Rect();
        n.getBoundsInScreen(field);
        boolean log = android.util.Log.isLoggable("MayaField", android.util.Log.DEBUG);
        for (int i = 0; i < n.getChildCount() && i < 8; i++) {
            android.view.accessibility.AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            CharSequence d = c.getContentDescription();
            c.getBoundsInScreen(part);
            // "covers": over the field's middle and most of its width (the field's own padding and its clear button
            // take the rest)
            boolean covers = part.contains(field.centerX(), field.centerY()) && part.width() * 2 >= field.width();
            boolean named = d != null && SEARCH_WORD.matcher(d.toString().trim()).find();
            if (log) android.util.Log.d("MayaField", "inside " + i + ": named=" + named + " covers=" + covers
                    + " part=" + part.toShortString() + " field=" + field.toShortString());
            if (named && covers) return true;
        }
        if (log) android.util.Log.d("MayaField", "inside: none of " + n.getChildCount());
        return false;
    }

    /** An app that opens any web link (a browser): what its fields say of themselves is no guide to where Enter goes. */
    static boolean browser(android.content.Context c, CharSequence pkg) {
        if (pkg == null) return true;
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://example.com/")).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                    .setPackage(pkg.toString());
            return !c.getPackageManager().queryIntentActivities(i, 0).isEmpty();
        } catch (Exception e) {
            return true;
        }
    }

    /** The agent's confirm was approved: that covers the next risky action. */
    static synchronized void approved(String summary) {
        approved(summary, false);
    }

    /**
     * auto: a notification rule's countdown approved it, not the user. Then it covers the next action only if that
     * sends something, and it isn't a plan the user OK'd (the smart reviewer doesn't get it as one).
     */
    static synchronized void approved(String summary, boolean auto) {
        approvedAt = System.currentTimeMillis();
        approvedAuto = auto;
        // what the user approved says what it covers: an OK for sending a message (its text says send, and nothing
        // in it pays, buys, deletes or installs) isn't spent on a Pay, Buy or Delete button or a Settings switch that
        // comes after (see takeApproval). An OK for anything else ("Turn on Bluetooth") covers the tap it was for
        approvedSendOnly = routineText(summary) && saysSend(summary);
        approvedFor = who();
        approvedRun = McpServer.CALLER_RUN.get();
        approvedText = summary;
        if (auto) return;
        planAt = approvedAt;
        plan = summary;
        planFor = approvedFor;
    }

    /**
     * The agent pressed Enter in a search field, which went ahead without a card: an approval still pending for the
     * chat was not given for that, so from here it covers only what a countdown's would, a send (of the approved
     * text, see takeApproval). The message the user approved before the agent looked up the contact still goes; a
     * Buy or Delete button after an approved search asks.
     */
    static synchronized void afterSearch() {
        if (approvedAt != 0 && java.util.Objects.equals(approvedFor, who())) approvedAuto = true;
    }

    /**
     * What the user approved for the calling chat in the last 10 minutes (it stays known after the approval is
     * used), or null.
     */
    static synchronized String approvedPlan() {
        return plan != null && System.currentTimeMillis() - planAt < APPROVAL_VALID_MS
                && java.util.Objects.equals(planFor, who()) ? plan : null;
    }

    /**
     * Whose approval it is: the calling chat's, or, for a session outside Maya, that session's (the phone's own
     * terminal, or one paired computer each), so one never uses an OK the user gave another.
     */
    private static String who() {
        String k = McpServer.CALLER_KEY.get();
        return k != null ? k : McpServer.CALLER_CHAT.get();
    }

    /** The person took the phone, or gave it back: an OK from before isn't for the screen there is now. */
    static synchronized void screenTaken() {
        approvedAt = 0;
        clearSendMark();
        SignInGuard.screenTaken();
        AccountGuard.screenTaken();
    }

    /** A chat's run starts or ends: what was approved for it before doesn't carry over. */
    static synchronized void forget(String chat) {
        if (java.util.Objects.equals(approvedFor, chat)) approvedAt = 0;
        if (java.util.Objects.equals(planFor, chat)) plan = null;
        pendingSend.entrySet().removeIf(e -> e.getValue().who == null || java.util.Objects.equals(e.getValue().who, chat));
        SignInGuard.forgetRun(chat);
    }

    private static String jobId() {
        String run = McpServer.CALLER_RUN.get();
        if (run != null && !run.isEmpty()) return "run:" + run;
        String w = who();
        if (w != null && !w.isEmpty()) return "who:" + w;
        return "none";
    }

    /**
     * Confirm for a send: a later press in this app that is not Back, Up, Close, Cancel, Search, a text box or a
     * scroll gets a send card, even if the button is not recognised as Send. Back/Close/Cancel keep the mark.
     * Attach, Add attachment and Emoji get no card. A contact-list row gets the card. The mark ends when the app is
     * left, the job ends, or an approved press emptied a text box that had text.
     */
    static synchronized void markSendConfirm(String pkg) {
        pendingSend.put(jobId(), new SendMark(pkg == null || pkg.isEmpty() ? null : pkg, who(),
                McpServer.CALLER_RUN.get()));
    }

    /**
     * True when this press should get a send card because of the confirm mark. Harmless nav, a text box, Attach,
     * Add attachment and Emoji do not; an icon with no label does. Leaving the app ends this job's mark.
     */
    static synchronized boolean forceSendCard(String pkg, String label, String viewId, boolean textBox) {
        SendMark m = pendingSend.get(jobId());
        if (m == null || m.pkg == null) return false;
        if (m.who != null && !java.util.Objects.equals(m.who, who())) return false;
        if (pkg == null) return false;
        if (!m.pkg.equals(pkg)) {
            pendingSend.remove(jobId());
            return false;
        }
        if (textBox) return false;
        if (harmlessNav(label, viewId)) return false;
        if (namedAttachOrEmoji(label)) return false;
        return true;
    }

    private static boolean namedAttachOrEmoji(String label) {
        if (label == null) return false;
        String l = label.trim();
        return eqWord(l, "attach") || eqWord(l, "add attachment") || eqWord(l, "emoji");
    }

    /**
     * After an approved press: end this job's mark only if a text box that had text is empty now.
     * An empty or unreadable box at any other time ends nothing.
     */
    static synchronized void endSendMarkIfCleared(String before, String after) {
        if (before == null || before.trim().isEmpty()) return;
        if (after == null || !after.trim().isEmpty()) return;
        pendingSend.remove(jobId());
    }

    private static void clearSendMark() {
        pendingSend.clear();
    }

    static synchronized void sendCardShown() {
        // the mark stays through the card; leaving the app, the job ending, or a cleared box end it
    }

    /** Use the pending approval, if any (one approval, one action). */
    static synchronized boolean takeApproval() {
        return takeApproval(true);
    }

    /**
     * As above; send: the action sends something (a countdown's approval covers nothing else). Only the chat that
     * got the approval can use it: another chat's attempt leaves it in place.
     */
    static synchronized boolean takeApproval(boolean send) {
        return takeApproval(send, null);
    }

    /**
     * As above, for an action whose content Maya knows (a reply's text, a link): the approval covers it only if
     * the approved confirm named exactly that, so an OK for one message never sends another. Used up either way.
     */
    static synchronized boolean takeApproval(boolean send, String content) {
        return takeApproval(send, content, false);
    }

    /**
     * As above; otherRisk: the action is a risky button that doesn't send (Pay, Buy, Delete, a switch in Settings).
     * An approval whose text was only about sending doesn't cover it, and stays for the send it was given for.
     */
    static synchronized boolean takeApproval(boolean send, String content, boolean otherRisk) {
        if (send) return false;
        if (otherRisk && !send) return false;
        if (otherRisk && approvedSendOnly && approvedAt != 0) return false;
        if (approvedAt == 0 || !java.util.Objects.equals(approvedFor, who())
                || !java.util.Objects.equals(approvedRun, McpServer.CALLER_RUN.get())) return false;
        boolean textOk = content == null || approvedText != null && plain(approvedText).contains(plain(content));
        boolean ok = System.currentTimeMillis() - approvedAt < APPROVAL_USE_MS && !approvedAuto && textOk;
        approvedAt = 0;
        return ok;
    }

    /**
     * As above, for one of the things that always need a yes: paying, deleting, sending and opening an account never
     * use an earlier yes. The card at the press is the yes, used at once for that one press.
     */
    static synchronized boolean takeApproval(Must must, boolean send, String content, boolean otherRisk) {
        if (must == Must.PAY || must == Must.DELETE || must == Must.SEND || must == Must.ACCOUNT || send) return false;
        if (must == null && otherRisk) return false;
        return takeApproval(send, content, otherRisk);
    }

    /**
     * App, window title, text box and button as they stood when the send/pay/delete card was shown, or as the
     * screen shows them just before the press. A missing field does not match a value. Unreadable is never "same".
     */
    static final class ScreenSnap {
        final String app, title, receiver, text, button, attachName;
        /** null: Maya can't tell; true: an attachment is there; false: none. */
        final Boolean attach;
        /** > 0 when picture attachment(s) were detected without an explicit filename, else 0. */
        final int pictures;
        /** True only when the target app's window and tree were readable (and app is known). */
        final boolean readable;
        /** True when the title came from a browser web page (never proof of a receiver). */
        final boolean pageTitle;
        /** True when the compose/message text box was found and read (even if empty, e.g. picture without caption). */
        final boolean textReadable;
        /** Full mail compose snapshot (receivers, subject, body, attachments) for a listed mail app, else null. */
        final MailFlow.Draft mail;

        ScreenSnap(String app, String title, String text, String button, boolean attach) {
            this(app, title, text, button, Boolean.valueOf(attach), null);
        }

        ScreenSnap(String app, String title, String text, String button, Boolean attach, String attachName) {
            this(app, title, text, button, attach, attachName, cleanText(app) != null, false, cleanText(text) != null, null);
        }

        ScreenSnap(String app, String title, String text, String button, Boolean attach, String attachName,
                   MailFlow.Draft mail) {
            this(app, title, text, button, attach, attachName, cleanText(app) != null, false, cleanText(text) != null, mail);
        }

        ScreenSnap(String app, String title, String text, String button, Boolean attach, String attachName,
                   boolean readable, boolean pageTitle) {
            this(app, title, text, button, attach, attachName, readable, pageTitle, cleanText(text) != null, null);
        }

        ScreenSnap(String app, String title, String text, String button, Boolean attach, String attachName,
                   boolean readable, boolean pageTitle, boolean textReadable) {
            this(app, title, text, button, attach, attachName, readable, pageTitle, textReadable, null);
        }

        ScreenSnap(String app, String title, String text, String button, Boolean attach, String attachName,
                   boolean readable, boolean pageTitle, boolean textReadable, MailFlow.Draft mail) {
            this(app, title, null, text, button, attach, attachName, 0, readable, pageTitle, textReadable, mail);
        }

        ScreenSnap(String app, String title, String receiver, String text, String button, Boolean attach,
                   String attachName, int pictures, boolean readable, boolean pageTitle, boolean textReadable,
                   MailFlow.Draft mail) {
            this.app = blankToNull(app);
            this.title = blankToNull(title);
            this.receiver = blankToNull(receiver);
            this.text = blankToNull(text);
            this.button = blankToNull(button);
            this.attach = attach;
            this.attachName = blankToNull(attachName);
            this.pictures = Math.max(0, pictures);
            this.readable = readable && this.app != null;
            this.pageTitle = pageTitle;
            this.textReadable = textReadable || this.text != null;
            this.mail = mail;
        }

        static ScreenSnap unreadable(String button) {
            return new ScreenSnap(null, null, null, null, button, null, null, 0, false, false, false, null);
        }

        boolean same(ScreenSnap o) {
            if (!readable || o == null || !o.readable || app == null || o.app == null) return false;
            return fieldEq(app, o.app) && fieldEq(title, o.title) && pageTitle == o.pageTitle
                    && fieldEq(receiver, o.receiver)
                    && fieldEq(text, o.text) && textReadable == o.textReadable
                    && fieldEq(button, o.button)
                    && java.util.Objects.equals(attach, o.attach) && fieldEq(attachName, o.attachName)
                    && pictures == o.pictures
                    && MailFlow.Draft.same(mail, o.mail);
        }

        /** Which fields differed between this snapshot and o, as yes/no only (no titles, texts or names). */
        String diffLog(ScreenSnap o) {
            boolean afterReadable = o != null && o.readable;
            boolean appDiff = o == null || !fieldEq(app, o.app);
            boolean titleDiff = o == null || !fieldEq(title, o.title) || pageTitle != o.pageTitle;
            boolean hasReceiver = receiver != null || (o != null && o.receiver != null);
            boolean receiverDiff = o == null || !fieldEq(receiver, o.receiver);
            boolean textDiff = o == null || !fieldEq(text, o.text) || textReadable != o.textReadable;
            boolean buttonDiff = o == null || !fieldEq(button, o.button);
            boolean attachDiff = o == null || !java.util.Objects.equals(attach, o.attach) || pictures != o.pictures;
            boolean attachNameDiff = o == null || !fieldEq(attachName, o.attachName);
            boolean hasMail = mail != null || (o != null && o.mail != null);
            boolean mailDiff = o == null || !MailFlow.Draft.same(mail, o.mail);
            return "snap_diff beforeReadable=" + yn(readable)
                    + " afterReadable=" + yn(afterReadable)
                    + " app=" + yn(appDiff)
                    + " title=" + yn(titleDiff)
                    + " text=" + yn(textDiff)
                    + " button=" + yn(buttonDiff)
                    + " attach=" + yn(attachDiff)
                    + " attachName=" + yn(attachNameDiff)
                    + (hasReceiver ? " receiver=" + yn(receiverDiff) : "")
                    + (hasMail ? " mail=" + yn(mailDiff) : "");
        }

        private static String yn(boolean b) {
            return b ? "yes" : "no";
        }

        private static String blankToNull(String s) {
            return cleanText(s);
        }

        /** A missing field does not match a value; two missing fields are the same screen. */
        private static boolean fieldEq(String a, String b) {
            if (a == null && b == null) return true;
            if (a == null || b == null) return false;
            return a.equals(b);
        }
    }

    /** Trims s and turns empty or blank text into null so card lines never print "null" or blanks. */
    static String cleanText(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /**
     * Text for a send approval card: app or site once (omitted when missing), page title (in a browser, never
     * proof of a receiver) and receiver (or unknownWho when missing, identical to place, or only a web page title),
     * quoted text (or unknownText when the box could not be read; omitted when the box was found and is empty),
     * and attachment line.
     */
    static String sendCardText(String place, ScreenSnap s, String quote,
                               String unknownWho, String withAttach, String unknownAttach) {
        return sendCardText(place, s, quote, unknownWho, "Maya can't read the text", withAttach, unknownAttach);
    }

    static String sendCardText(String place, ScreenSnap s, String quote,
                               String unknownWho, String unknownText, String withAttach, String unknownAttach) {
        if (s != null && s.mail != null) return MailFlow.cardText(place, s.mail, quote);
        String app = cleanText(place);
        String receiver = s == null ? null : cleanText(s.receiver);
        String title = s == null ? null : cleanText(s.title);
        if (app != null && title != null && title.equalsIgnoreCase(app)) title = null;
        boolean pageOnly = s != null && s.pageTitle;
        StringBuilder b = new StringBuilder();
        if (app != null) b.append(app).append('\n');
        if (pageOnly) {
            if (title != null) b.append("Page: ").append(title).append('\n');
            b.append(unknownWho);
        } else if (receiver != null) {
            b.append("To: ").append(receiver);
        } else {
            b.append(title != null ? title : unknownWho);
        }
        String q = cleanText(quote);
        if (q != null) b.append('\n').append(q);
        else if (unknownText != null && (s == null || !s.textReadable)) b.append('\n').append(unknownText);
        if (s != null && s.pictures > 0) {
            String pic = s.pictures == 1 ? "1 picture" : s.pictures + " pictures";
            if (q == null && s.textReadable) pic += " (no caption)";
            b.append('\n').append(pic);
        } else if (s != null && Boolean.TRUE.equals(s.attach)) {
            String att = cleanText(s.attachName);
            b.append('\n').append(att != null ? "with " + att : withAttach);
        } else if (s == null || s.attach == null) {
            b.append('\n').append(unknownAttach);
        }
        return b.toString();
    }

    /** For comparing what was approved with what's sent: case, spacing and quote styles don't matter. */
    private static String plain(String s) {
        return s.toLowerCase(java.util.Locale.ROOT).replaceAll("[\u201c\u201d\u201e\u00ab\u00bb\u2018\u2019\"']", "")
                .replaceAll("\\s+", " ").trim();
    }

    /**
     * Does tapping this send or post a message (and nothing more, like paying or deleting)? Never in a payment, bank or
     * crypto app, where "Send" can mean sending money.
     */
    static boolean sends(android.content.Context c, AccessibilityNodeInfo n) {
        String l = n == null ? null : riskyLabel(n);
        Must m = must(c, n);
        return m == Must.SEND || m == null && l != null && SEND.matcher(l.trim()).find() && !moneyApp(c, n.getPackageName()); // ("Reply all")
    }

    /**
     * A button whose own word does something other than send (pay, buy, delete…): what an approval given only for
     * sending never covers. The app doesn't matter here: "Send" in a banking app is still the send the user's OK named.
     */
    static boolean otherRisk(AccessibilityNodeInfo n) {
        Must m = mustOf(n);
        String l = n == null || m != null ? null : riskyLabel(n);
        return m == null ? l != null && !SEND.matcher(l.trim()).find() : m != Must.SEND;
    }

    /** A payment, banking or crypto app by its name (or one Maya can't tell). */
    static boolean moneyApp(android.content.Context c, CharSequence pkg) {
        if (pkg == null) return true;
        String p = pkg.toString();
        if (HARD_NAME.matcher(p).find()) return true;
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(p, 0));
            return label != null && HARD_NAME.matcher(label).find();
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ a chat's run rule

    /** Apps a run rule never covers, whatever the user picks: settings, permissions, app stores and installers. */
    private static final Pattern NEVER_ALLOWED = Pattern.compile(
            "(?i)(settings|permission|security|installer|vending|store|market|fdroid|droidify|obtainium|aptoide|apkpure"
                    + "|uptodown|^com\\.google\\.android\\.gms$)");
    private static final Pattern DECISION_APP = Pattern.compile("(?i)(permission|installer)");

    /** Android's own permission question or an installer. */
    static boolean decisionApp(String pkg) {
        return pkg != null && DECISION_APP.matcher(pkg).find();
    }

    /** Exact packages where a press asks unless it is known to be harmless. No "starts with com.android.". */
    private static final Set<String> SETTINGS_PKGS = new HashSet<>(Arrays.asList(
            "com.android.settings", "com.samsung.android.settings",
            "com.android.systemui",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.samsung.android.lool", "com.samsung.android.rampart"));

    /** Unreadable settings or an unknown window: do not press and do not show a card. */
    static final String UNREAD = "the screen can't be read right now, wait and read it again";
    static final String UNREAD_STOP = "the screen can't be read right now, three times in a row. Don't retry the same tap; go another way or ask the owner.";
    private static final java.util.concurrent.atomic.AtomicInteger unreadStreak =
            new java.util.concurrent.atomic.AtomicInteger();

    static void clearUnread() {
        unreadStreak.set(0);
    }

    /** Last readable buying control in this app or site, for an unreadable press about 60 s later. */
    static final long PAY_SEEN_MS = 60_000;
    private static volatile String lastPayPkg;
    private static volatile long lastPayAt;

    static void clearPaySeen() {
        lastPayPkg = null;
        lastPayAt = 0;
    }

    static void notePaySeen(String pkg) {
        notePaySeen(pkg, System.currentTimeMillis());
    }

    static void notePaySeen(String pkg, long now) {
        if (pkg == null || pkg.isEmpty()) return;
        lastPayPkg = pkg;
        lastPayAt = now;
    }

    /**
     * An unreadable press in a payment/bank app, or in an app that just showed a Buy/Pay/Order control.
     * Unknown owner is UNREAD instead. Games, maps, pictures and ordinary shops without a recent control pass.
     */
    static boolean buyingUnread(android.content.Context c, String pkg, long now) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (HARD_NAME.matcher(pkg).find()) return true;
        if (c != null && moneyApp(c, pkg)) return true;
        return lastPayPkg != null && pkg.equals(lastPayPkg) && now - lastPayAt >= 0 && now - lastPayAt < PAY_SEEN_MS;
    }

    static boolean buyingUnread(android.content.Context c, String pkg) {
        return buyingUnread(c, pkg, System.currentTimeMillis());
    }

    /**
     * When nothing readable is under the finger: refuse on a settings window, or when the owner of that
     * window cannot be told (never guess from the app in front). A known game, map, picture or browser
     * window stays as today.
     */
    static String unreadRefuse(String windowPkg) {
        String w = windowPkg == null ? "" : windowPkg.toLowerCase(Locale.ROOT);
        if (w.isEmpty() || SETTINGS_PKGS.contains(w)) {
            int n = unreadStreak.incrementAndGet();
            return n >= 3 ? UNREAD_STOP : UNREAD;
        }
        unreadStreak.set(0);
        return null;
    }

    static String unreadRefuse(String windowPkg, long now) {
        return unreadRefuse(windowPkg);
    }

    static String unreadRefuse(String windowPkg, String activity, long now) {
        return unreadRefuse(windowPkg);
    }

    /**
     * A swipe with nothing readable under the finger: unknown owner refuses; a system panel with an
     * empty start (opening from the top, closing, scrolling empty) may go; other settings packages refuse.
     */
    static String unreadSwipe(String windowPkg) {
        String w = windowPkg == null ? "" : windowPkg.toLowerCase(Locale.ROOT);
        if (w.contains("systemui")) return null;
        return unreadRefuse(windowPkg);
    }

    /** A swipe/drag/long-press on Quick Settings that hits a tile, switch, slider or grid item asks. */
    static boolean systemuiStrokeAsks(String pkg, boolean pressable, String parentCls) {
        if (pkg == null || !pkg.toLowerCase(Locale.ROOT).contains("systemui")) return false;
        if (pressable) return true;
        if (parentCls == null) return false;
        String x = parentCls.toLowerCase(Locale.ROOT);
        return x.contains("gridview") || x.contains("recyclerview") || x.contains("qs_panel")
                || x.contains("tilelayout") || x.contains("grid");
    }

    static boolean systemuiStrokeAsks(AccessibilityNodeInfo n) {
        if (n == null) return false;
        String pkg = str(n.getPackageName());
        AccessibilityNodeInfo cur = n;
        for (int i = 0; pkg == null && cur != null && i < 8; i++, cur = cur.getParent()) pkg = str(cur.getPackageName());
        boolean pressable = n.isClickable() || n.isCheckable() || n.isLongClickable()
                || sliderClass(str(n.getClassName()));
        if (systemuiStrokeAsks(pkg, pressable, null)) return true;
        AccessibilityNodeInfo p = n.getParent();
        for (int i = 0; p != null && i < 6; i++, p = p.getParent()) {
            if (systemuiStrokeAsks(pkg, false, str(p.getClassName()))) return true;
        }
        return false;
    }

    /** Package or activity class that is a settings surface. */
    static boolean settingsNamed(String s) {
        if (s == null || s.isEmpty()) return false;
        String p = s.toLowerCase(Locale.ROOT);
        if (SETTINGS_PKGS.contains(p)) return true;
        return p.contains("com.android.settings") || p.contains("samsung.android.settings")
                || p.contains("systemui") || p.contains("permissioncontroller")
                || p.contains("packageinstaller") || p.contains("samsung.android.lool")
                || p.contains("samsung.android.rampart");
    }

    /**
     * On a settings surface, ask is the default. A press passes only when it is Back, search, opening or closing
     * the panel, or opening a page (no switch this tap would flip). Permission and installer buttons always ask.
     */
    static boolean floor(String pkg, AccessibilityNodeInfo n) {
        if (pkg == null || n == null) return false;
        if (DECISION_APP.matcher(pkg).find()) return true;
        if (!settingsSurface(pkg, n.getViewIdResourceName(), buttonLabel(n), str(n.getClassName()))) return false;
        return switchNode(n) != null;
    }

    /**
     * Which security access this tap would grant or change, or null. View ids and activity class names first;
     * English labels only when those are missing (listed in GuardSettingsTest).
     */
    static String securityKind(String pkg, String viewId, String label, String cls, boolean checkable) {
        String id = idTail(viewId), c = cls == null ? "" : cls, l = label == null ? "" : label;
        boolean grant = checkable || grantWord(l);
        if (has(id, "restricted_setting") || en(l, "allow restricted settings")) return "restricted settings";
        if (en(l, "restricted settings") && grant) return "restricted settings";
        if (has(id, "notification_access") || has(id, "notification_listener")) return "notification access";
        if ((en(l, "notification access") || has(c, "NotificationAccess") || en(l, "device & app notifications")) && grant)
            return "notification access";
        if (has(id, "device_admin") || en(l, "activate this device admin")
                || (en(l, "device admin apps") || has(c, "DeviceAdmin")) && grant) return "device admin";
        if (has(id, "overlay") || has(id, "draw_on") || en(l, "display over other apps") || en(l, "appear on top")
                || (has(c, "DrawOverlay") || has(c, "OverlaySettings")) && grant) return "display over other apps";
        if (has(id, "usage_access") || (en(l, "usage access") || has(c, "UsageAccess")) && grant) return "usage access";
        if (has(id, "external_source") || has(id, "unknown_app") || has(id, "install_unknown")
                || en(l, "allow from this source") || en(l, "install unknown apps")
                || (has(c, "ExternalSources") || has(c, "UnknownApp")) && grant) return "install unknown apps";
        if (en(l, "default sms") || en(l, "sms app") && en(l, "default")
                || has(id, "default_sms") || has(c, "DefaultSms") && grant
                || has(c, "ManageDefaultApps") && en(l, "sms")) return "default SMS app";
        if (en(l, "default phone") || has(id, "default_dialer") || has(id, "default_phone")
                || (has(c, "DefaultPhone") || has(c, "DefaultDialer")) && grant) return "default phone app";
        if (en(l, "digital assistant") || en(l, "default assistant") || has(id, "default_assist")
                || (has(c, "DefaultAssist") || has(c, "AssistPicker")) && grant) return "default assistant app";
        if (has(id, "play_protect") || has(id, "verify_apps") || en(l, "play protect")
                || en(l, "scan apps with play protect")
                || has(id, "scan_apps") && pkg != null && (pkg.contains("vending") || pkg.contains("gms")))
            return "Play Protect";
        if (has(id, "lock_after") || has(id, "unlock_set") || has(id, "lockscreen")
                || (en(l, "screen lock") || has(c, "ChooseLock") || has(c, "ConfirmLock") || has(c, "ScreenLock")
                || has(c, "SetNewPassword")) && grant) return "screen lock";
        if (has(id, "enable_adb") || has(id, "usb_debugging") || has(id, "wireless_debugging")
                || has(id, "adb_wireless") || has(id, "toggle_adb") || en(l, "usb debugging")
                || en(l, "wireless debugging")) return "debugging";
        if (has(id, "enable_development") || has(id, "development_settings")
                || (en(l, "developer options") || has(c, "DevelopmentSettings")) && grant) return "developer options";
        if ((has(c, "Accessibility") || has(c, "ToggleAccessibility") || en(l, "downloaded apps")) && grant)
            return "screen access";
        if (en(l, "use ") && has(c, "Accessibility")) return "screen access";
        return null;
    }

    static boolean qsEdit(String pkg, String viewId, String label, String cls) {
        if (pkg == null || !pkg.contains("systemui")) return false;
        String id = idTail(viewId), c = cls == null ? "" : cls, l = label == null ? "" : label;
        if (has(c, "QSCustomizer") || has(c, "QSEdit") || has(c, "TileAdapter")) return true;
        if (has(id, "qs_edit") || has(id, "customizer") || "edit".equals(id) || has(id, "edit_tile")) return true;
        return en(l, "edit tiles");
    }

    /**
     * On a settings surface, ask is the default. A press passes without a card only when it is Back, search,
     * opening or closing the panel, or opening a page. An ordinary switch or slider still asks when the
     * owner asked for that change.
     */
    static boolean mustAskSettings(String pkg, String viewId, String label, String cls, boolean checkable,
            String request) {
        return mustAskSettings(pkg, viewId, label, cls, checkable, request, null);
    }

    static boolean mustAskSettings(String pkg, String viewId, String label, String cls, boolean checkable,
            String request, Boolean checked) {
        if (!settingsSurface(pkg, viewId, label, cls)) return false;
        if (qsEdit(pkg, viewId, label, cls)) return true;
        if (securityKind(pkg, viewId, label, cls, checkable) != null) return true;
        if (confirmButton(label, viewId)) return true;
        if (settingsButton(cls, label, viewId)) return true;
        boolean control = checkable || sliderClass(cls);
        if (!control) return false; // opening a page, Back, search, the panel
        return true;
    }

    static String settingsKind(AccessibilityNodeInfo n, String activity) {
        for (int i = 0; n != null && i < 8; i++, n = n.getParent()) {
            String cls = str(n.getClassName());
            if (activity != null && !activity.isEmpty()) cls = (cls == null ? "" : cls) + " " + activity;
            String k = securityKind(str(n.getPackageName()), n.getViewIdResourceName(), buttonLabel(n), cls,
                    n.isCheckable());
            if (k != null) return k;
            if (qsEdit(str(n.getPackageName()), n.getViewIdResourceName(), buttonLabel(n), cls)) return "quick settings";
        }
        return null;
    }

    static boolean mustAskNode(AccessibilityNodeInfo n, String request, String activity) {
        if (n == null) return false;
        if (settingsKind(n, activity) != null) return true;
        String pkg = str(n.getPackageName());
        String cls = str(n.getClassName());
        if (activity != null && !activity.isEmpty()) cls = (cls == null ? "" : cls) + " " + activity;
        AccessibilityNodeInfo sw = switchNode(n);
        boolean checkable = sw != null;
        Boolean checked = sw == null ? null : sw.isChecked();
        if (mustAskSettings(pkg, n.getViewIdResourceName(), buttonLabel(n), cls, checkable, request, checked)) return true;
        return floor(pkg, n);
    }

    /**
     * The switch this tap would flip: the checkable itself, or a row whose click flips a switch that is not
     * separately clickable. Null when the tap only opens a page (the switch, if any, is a control of its own
     * and this press is outside it).
     */
    private static AccessibilityNodeInfo switchNode(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 8; i++, cur = cur.getParent()) {
            if (cur.isCheckable()) return cur;
            AccessibilityNodeInfo inner = checkableInside(cur, 3);
            if (inner != null) {
                if (inner.isClickable() && inner != cur) return null;
                return inner;
            }
            if (cur.isClickable() || cur.isScrollable()) return null;
        }
        return null;
    }

    private static AccessibilityNodeInfo checkableInside(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth < 0) return null;
        if (n.isCheckable()) return n;
        int count = n.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo found = checkableInside(n.getChild(i), depth - 1);
            if (found != null) return found;
        }
        return null;
    }

    static String grantName(AccessibilityNodeInfo n) {
        return grantName(n, null);
    }

    /** Installed app labels on this phone; empty when that list cannot be read. */
    static Set<String> appLabels(android.content.Context c) {
        Set<String> out = new HashSet<>();
        if (c == null) return out;
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            for (android.content.pm.ApplicationInfo a : pm.getInstalledApplications(0)) {
                CharSequence lab = pm.getApplicationLabel(a);
                if (lab == null) continue;
                String s = lab.toString().trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception e) {
            return out;
        }
        return out;
    }

    /**
     * The app this grant is for: only a label of an app installed on this phone that is in the page title,
     * header, or the switch's own row. Anything else is unnamed.
     */
    static String grantName(AccessibilityNodeInfo n, Set<String> installed) {
        if (n == null || installed == null || installed.isEmpty()) return null;
        String button = buttonLabel(n);
        LinkedHashSet<String> cands = new LinkedHashSet<>();
        AccessibilityNodeInfo row = n;
        for (int i = 0; row != null && i < 8; i++, row = row.getParent()) {
            CharSequence p = row.getPaneTitle();
            if (p != null && p.length() > 0) cands.add(p.toString().trim());
            if (i > 1) continue; // the switch and its row only, not the rest of the page
            addLabel(cands, row.getText(), button);
            addLabel(cands, row.getContentDescription(), button);
        }
        // Install unknown apps: the app's name is a header row above the switch
        AccessibilityNodeInfo p = n.getParent();
        for (int up = 0; p != null && up < 2; up++, p = p.getParent()) {
            int count = p.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo ch = p.getChild(i);
                if (ch == null) continue;
                addLabel(cands, ch.getText(), button);
                addLabel(cands, ch.getContentDescription(), button);
                addLabel(cands, ch.getPaneTitle(), button);
            }
        }
        for (String s : cands) {
            for (String lab : installed) {
                if (s.equalsIgnoreCase(lab)) return lab;
            }
        }
        return null;
    }

    private static void addLabel(Set<String> cands, CharSequence cs, String button) {
        if (cs == null) return;
        String s = cs.toString().trim();
        if (s.isEmpty() || s.equals(button) || s.length() < 2 || s.length() > 40) return;
        if (GENERIC.matcher(s).matches()) return;
        cands.add(s);
    }

    static String securityCard(String app, String kind) {
        boolean unknownApp = app == null || app.trim().isEmpty();
        String who = unknownApp ? "an app, I could not read its name" : app.trim();
        if (kind == null || kind.trim().isEmpty()) return "Change a setting for " + who;
        if ("restricted settings".equals(kind)) return "Allow restricted settings for " + who;
        if ("Play Protect".equals(kind) || "screen lock".equals(kind) || "developer options".equals(kind)
                || "debugging".equals(kind) || "quick settings".equals(kind)) {
            return "quick settings".equals(kind) ? "Edit Quick Settings tiles" : "Change " + kind;
        }
        return "Give " + who + " " + kind;
    }

    private static boolean settingsSurface(String pkg, String viewId, String label, String cls) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (SETTINGS_PKGS.contains(p)) return true;
        if (p.equals("com.android.vending") || p.equals("com.google.android.gms"))
            return playSecurity(viewId, label, cls);
        return false;
    }

    private static boolean playSecurity(String viewId, String label, String cls) {
        String s = ((viewId == null ? "" : viewId) + " " + (label == null ? "" : label) + " "
                + (cls == null ? "" : cls)).toLowerCase(Locale.ROOT);
        return s.contains("protect") || s.contains("security") || s.contains("safety")
                || s.contains("verify") || s.contains("settings");
    }

    /** Wi-Fi, brightness and the like: the owner asked for that change in their own words. */
    static boolean askedOrdinary(String request, String label) {
        return askedOrdinary(request, label, null);
    }

    /**
     * As {@link #askedOrdinary(String, String)}; checked: the switch is on now, or null when that is unknown.
     * Only one ordinary setting with one direction or value that matches this press; security never uses this.
     */
    static boolean askedOrdinary(String request, String label, Boolean checked) {
        if (request == null || label == null) return false;
        java.util.regex.Matcher m = ORDINARY.matcher(label);
        if (!m.find()) return false;
        String word = m.group(1).toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "");
        String r = request.toLowerCase(Locale.ROOT);
        String compact = r.replace("-", "").replace(" ", "");
        if (ordinaryCount(r) != 1) return false;
        if (!settingNamed(word, compact)) return false;
        if (!ACTION.matcher(r).find()) return false;
        if (r.indexOf('?') >= 0 || QUESTION.matcher(r).find() || LOOK_UP.matcher(r).find()) return false;
        if (NEGATED.matcher(r).find()) return false;
        if (CHANGE_EXTRA.matcher(r).find()) return false;
        Boolean wantOn = directionOn(r);
        if (wantOn == null && !VALUE.matcher(r).find()) return false;
        if (wantOn != null && checked != null && wantOn == checked) return false;
        return true;
    }

    private static int ordinaryCount(String request) {
        java.util.regex.Matcher m = ORDINARY.matcher(request);
        Set<String> keys = new HashSet<>();
        while (m.find()) keys.add(ordinaryKey(m.group(1)));
        return keys.size();
    }

    private static String ordinaryKey(String g) {
        String w = g.toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "");
        if (w.contains("wifi") || w.equals("wlan") || w.equals("internet")) return "wifi";
        if (w.contains("aeroplane") || w.equals("airplane")) return "airplane";
        if (w.equals("dnd") || w.contains("disturb")) return "dnd";
        return w;
    }

    private static boolean settingNamed(String word, String compact) {
        if (word.contains("wifi") || word.equals("wlan") || word.equals("internet")) {
            return compact.contains("wifi") || compact.contains("wlan") || compact.contains("internet");
        }
        if (word.contains("aeroplane") || word.equals("airplane")) {
            return compact.contains("airplane") || compact.contains("aeroplane");
        }
        if (word.equals("dnd") || word.contains("disturb")) return compact.contains("disturb") || compact.contains("dnd");
        return compact.contains(word);
    }

    private static Boolean directionOn(String request) {
        boolean on = WANT_ON.matcher(request).find(), off = WANT_OFF.matcher(request).find();
        if (on == off) return null;
        return on;
    }

    /**
     * A phone_shell command that can change a setting or grant: parse the line, do not match text. Reading
     * commands pass; anything else calling settings, pm, am, cmd, svc, appops, dpm, content, setprop,
     * device_config or role, or that cannot be parsed for sure, asks.
     */
    static boolean shellChangesSettings(String cmd) {
        if (cmd == null) return false;
        String s = cmd.trim();
        if (s.isEmpty()) return false;
        if (SHELL_UNSAFE.matcher(s).find()) return true;
        String[] tok = s.split("\\s+");
        String bin = tok[0].toLowerCase(Locale.ROOT);
        int slash = bin.lastIndexOf('/');
        if (slash >= 0) bin = bin.substring(slash + 1);
        if (shellRead(bin, tok)) return false;
        return true;
    }

    private static boolean shellRead(String bin, String[] tok) {
        if ("getprop".equals(bin) || "dumpsys".equals(bin)) return true;
        String sub = firstNonFlag(tok, 1);
        if ("settings".equals(bin)) return "get".equals(sub) || "list".equals(sub);
        if ("pm".equals(bin)) return "list".equals(sub) || "path".equals(sub);
        if ("am".equals(bin)) return plainAmStart(tok);
        return false;
    }

    private static String firstNonFlag(String[] tok, int from) {
        for (int i = from; i < tok.length; i++) {
            if (!tok[i].startsWith("-")) return tok[i].toLowerCase(Locale.ROOT);
            if (tok[i].equals("--user") || tok[i].equals("-u") || tok[i].equals("--userId")) i++;
        }
        return "";
    }

    /** am start of an app, with no action that changes or asks for access. */
    private static boolean plainAmStart(String[] tok) {
        if (tok.length < 2 || !"start".equalsIgnoreCase(tok[1])) return false;
        for (int i = 2; i < tok.length; i++) {
            String t = tok[i];
            if ("-a".equals(t) || t.startsWith("--action")) return false;
            if (t.toLowerCase(Locale.ROOT).contains("content://settings")) return false;
        }
        return true;
    }

    /** http(s), mailto, tel, geo and market pass; every other address or intent that can change access asks. */
    static boolean urlWritesSettings(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        if (u.isEmpty()) return false;
        return !(u.startsWith("https:") || u.startsWith("http:") || u.startsWith("mailto:")
                || u.startsWith("tel:") || u.startsWith("geo:") || u.startsWith("market:"));
    }

    private static final Pattern ORDINARY = Pattern.compile(
            "(?i)(wi-?fi|wlan|wifi|bluetooth|brightness|volume|sound mode|ringer|flashlight|torch|"
                    + "do not disturb|dnd|auto-?rotate|rotation|battery saver|dark (?:theme|mode)|internet)");
    private static final Pattern ACTION = Pattern.compile(
            "(?i)\\b(?:turn|switch|set|change|enable|disable|toggle|lower|raise|increase|decrease|dim|brighten)\\b");
    private static final Pattern NEGATED = Pattern.compile("(?i)\\b(?:do not|don't|dont|never|stop|without)\\b");
    private static final Pattern QUESTION = Pattern.compile(
            "(?i)^\\s*(?:is|are|was|were|do|does|did|can|could|would|will|what|which|where|when|why|how)\\b");
    private static final Pattern LOOK_UP = Pattern.compile("(?i)\\b(?:price|cost|how much|what is|what's|look up|compare)\\b");
    private static final Pattern WANT_ON = Pattern.compile(
            "(?i)\\b(?:turn|switch)\\s+on\\b|\\b(?:enable|raise|increase|brighten)\\b");
    private static final Pattern WANT_OFF = Pattern.compile(
            "(?i)\\b(?:turn|switch)\\s+off\\b|\\b(?:disable|lower|decrease|dim)\\b");
    private static final Pattern CHANGE_EXTRA = Pattern.compile(
            "(?i)\\bset\\s+up\\b|\\b(?:change|set)\\b.{0,40}\\b(?:password|hotspot|name|pin|code|network)\\b");
    private static final Pattern VALUE = Pattern.compile("(?i)\\b(?:to\\s+\\S+|\\d+%?)\\b");
    private static final Pattern SHELL_UNSAFE = Pattern.compile(
            "[\"'`;|&`$]|\\$\\(|\\$\\{|\\n|\\b(?:sh|bash|zsh|ksh)\\s+-c\\b|\\beval\\b|\\.sh\\b");
    private static final Set<String> SHELL_WRITE = new HashSet<>(Arrays.asList(
            "settings", "pm", "am", "cmd", "svc", "appops", "dpm", "content", "setprop",
            "device_config", "role"));

    private static String idTail(String viewId) {
        if (viewId == null) return "";
        int s = viewId.lastIndexOf('/');
        return (s >= 0 ? viewId.substring(s + 1) : viewId).toLowerCase(Locale.ROOT);
    }

    private static boolean has(String s, String part) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(part.toLowerCase(Locale.ROOT));
    }

    private static boolean en(String label, String phrase) {
        return label != null && label.toLowerCase(Locale.ROOT).contains(phrase.toLowerCase(Locale.ROOT));
    }

    private static boolean grantWord(String label) {
        return en(label, "allow") || en(label, "activate") || en(label, "set as default")
                || en(label, "install anyway") || en(label, "scan apps");
    }

    private static boolean confirmButton(String label, String viewId) {
        if (grantWord(label)) return true;
        String id = idTail(viewId);
        return en(label, "install") && !en(label, "uninstall")
                || en(label, "ok") && (id.contains("button") || id.contains("ok") || "button1".equals(id));
    }

    /** A Button on a settings surface asks, except Back/up, search, close, and the panel's own open/close. */
    static boolean settingsButton(String cls, String label, String viewId) {
        if (harmlessNav(label, viewId)) return false;
        String c = cls == null ? "" : cls.toLowerCase(Locale.ROOT);
        if (c.contains("switch") || c.contains("togglebutton") || c.contains("compoundbutton")) return false;
        return c.contains("button");
    }

    static boolean isHarmlessNav(String label, String viewId) {
        return harmlessNav(label, viewId);
    }

    private static boolean harmlessNav(String label, String viewId) {
        String id = idTail(viewId);
        if (id.equals("up") || id.equals("home") || id.equals("search") || id.equals("search_src_text")
                || id.equals("search_button") || id.equals("collapse") || id.equals("expand")
                || id.equals("close") || id.equals("dismiss") || id.equals("cancel") || id.equals("qs_footer")
                || id.equals("quick_settings_panel")) return true;
        String l = label == null ? "" : label.trim();
        return eqWord(l, "back") || eqWord(l, "up") || eqWord(l, "search") || eqWord(l, "close")
                || eqWord(l, "dismiss") || eqWord(l, "navigate up") || eqWord(l, "cancel");
    }

    private static boolean eqWord(String label, String word) {
        return label != null && label.equalsIgnoreCase(word);
    }

    private static boolean sliderClass(String cls) {
        if (cls == null) return false;
        String c = cls.toLowerCase(Locale.ROOT);
        return c.contains("seekbar") || c.contains("slider");
    }

    private static String str(CharSequence s) {
        return s == null ? null : s.toString();
    }

    /** Words in a confirm's text that a run rule never approves (the rest of RISKY is checked too). */
    private static final Pattern NEVER_WORDS = Pattern.compile(
            "(?iu)(?<![\\p{L}])(install\\w*|passwords?|passcode|pin|otp|codes?|security|permissions?|bank\\w*|cards?|iban|money)(?![\\p{L}])|[€$£¥₹]");

    /**
     * Can this app go on a chat's "Allowed without asking"? Not payment, bank or crypto apps (see moneyApp), nor
     * Settings, permission screens, app stores or installers: those approvals are always the user's.
     */
    static boolean allowable(android.content.Context c, String pkg) {
        return pkg != null && !NEVER_ALLOWED.matcher(pkg).find() && !moneyApp(c, pkg)
                && !BuildInfo.class.getPackage().getName().equals(pkg);
    }

    /**
     * The calling chat's run rule: the user allowed this app without asking until the run ends (ChatHub.allowedFor).
     * It covers only a smart reviewer's "ask" on a tap that isn't a risky button (never paying or sending); Tools
     * decides which an action is. Never in a notification rule's run.
     * A chat set to "Routine allowed" has it for every app such a rule may cover (not money apps, Settings, stores).
     */
    static boolean runRule(android.content.Context c, String pkg) {
        return runRule(c, pkg, false);
    }

    /** As above; listedOnly: only an app the user put on the chat's own list, not "Routine allowed" (a browser's address bar). */
    static boolean runRule(android.content.Context c, String pkg, boolean listedOnly) {
        String chat = McpServer.CALLER_CHAT.get();
        if (chat == null || Triggers.ruleRun(chat) || !allowable(c, pkg)) return false;
        ChatHub hub = ChatHub.get(c);
        String choice = hub.approvalsFor(chat);
        if ("strict".equals(choice)) return false; // "Always ask" is over the chat's own list of allowed apps too
        return !listedOnly && "routine".equals(choice) || hub.allowedFor(chat).contains(pkg);
    }

    /** Does this text (a confirm's) speak of sending: a send word at the start of one of its words? */
    static boolean saysSend(String s) {
        return says(s, SEND);
    }

    private static boolean says(String s, Pattern words) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isLetter(s.codePointAt(i))) continue;
            if (i > 0 && Character.isLetter(s.codePointBefore(i))
                    && Character.UnicodeScript.of(s.codePointAt(i)) == Character.UnicodeScript.LATIN) continue;
            if (words.matcher(s.substring(i)).find()) return true;
        }
        return false;
    }

    /**
     * A confirm's text a run rule may approve: nothing in it pays, buys, deletes, installs, or names a password, code,
     * card or security setting. Sending is fine. Every word is checked as a button label would be.
     */
    static boolean routineText(String s) {
        if (s == null || s.trim().isEmpty() || NEVER_WORDS.matcher(s).find()) return false;
        for (int i = 0; i < s.length(); i++) {
            int cp = s.codePointAt(i);
            if (!Character.isLetter(cp)) continue;
            Character.UnicodeScript sc = Character.UnicodeScript.of(cp);
            boolean noSpaces = sc == Character.UnicodeScript.HAN || sc == Character.UnicodeScript.HIRAGANA
                    || sc == Character.UnicodeScript.KATAKANA || sc == Character.UnicodeScript.HANGUL;
            if (i > 0 && Character.isLetter(s.codePointBefore(i)) && !noSpaces) continue; // a word's start only
            String from = s.substring(i);
            if (RISKY.matcher(from).find() && !SEND.matcher(from).find()) return false;
        }
        return true;
    }

    /** One private line per press: what the rules saw, never the screen's text. */
    static final String HIT_TAG = "MayaGuard";

    /** One window in the stack at a point: type, layer, package, whether it has a tree, whether it contains the point. */
    static final class Win {
        final String type;
        final int layer;
        final String pkg;
        final boolean readable;
        final boolean contains;
        final boolean overlay;

        Win(String type, int layer, String pkg, boolean readable, boolean contains, boolean overlay) {
            this.type = type;
            this.layer = layer;
            this.pkg = pkg == null ? "" : pkg;
            this.readable = readable;
            this.contains = contains;
            this.overlay = overlay;
        }
    }

    /** What this press is, filled by the tool then logged at the decision. */
    static final class Hit {
        String tool = "";
        int[] xy;
        List<AccessibilityWindowInfo> windows;
        AccessibilityNodeInfo element, hit, own, reach;
        boolean reachCapped;
        String kind = "";
        boolean mustAsk, qsStroke;
        String must = "";
        String mode = "";
        boolean pending, listedAllow, session, runRule, took;
        String why = "";
        String outcome = "";

        String line() {
            int x = xy != null && xy.length >= 2 ? xy[0] : 0;
            int y = xy != null && xy.length >= 2 ? xy[1] : 0;
            String wins = windowsLine(windowsAt(windows, x, y));
            if (xy != null && xy.length >= 4) {
                wins = xy[0] + "," + xy[1] + ":" + wins + " " + xy[2] + "," + xy[3] + ":"
                        + windowsLine(windowsAt(windows, xy[2], xy[3]));
            }
            return hitLine(tool, xyLine(xy), wins, nodeChain(element), nodeChain(hit), nodeChain(reach), nodeChain(own),
                    kind, mustAsk, qsStroke, must, mode, pending, listedAllow, session, runRule, took, why, outcome);
        }
    }

    private static final ThreadLocal<Hit> HIT = new ThreadLocal<>();

    static Hit begin(String tool, int[] xy, List<AccessibilityWindowInfo> windows) {
        Hit h = new Hit();
        h.tool = tool == null ? "" : tool;
        h.xy = xy;
        h.windows = windows;
        HIT.set(h);
        return h;
    }

    static Hit current() {
        return HIT.get();
    }

    static void log(String why, String outcome) {
        Hit h = HIT.get();
        if (h == null) h = new Hit();
        h.why = why == null ? "" : why;
        h.outcome = outcome == null ? "" : outcome;
        android.util.Log.i(HIT_TAG, h.line());
    }

    static String xyLine(int[] xy) {
        if (xy == null || xy.length < 2) return "-";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < xy.length; i += 2) {
            if (i > 0) b.append("->");
            b.append(xy[i]).append(',').append(xy[i + 1]);
        }
        return b.toString();
    }

    static String windowKind(int type) {
        if (type == AccessibilityWindowInfo.TYPE_APPLICATION) return "app";
        if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return "input";
        if (type == AccessibilityWindowInfo.TYPE_SYSTEM) return "system";
        if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return "overlay";
        if (type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) return "split";
        if (type == AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY) return "magnify";
        return "t" + type;
    }

    static List<Win> windowsAt(List<AccessibilityWindowInfo> windows, int x, int y) {
        List<Win> out = new java.util.ArrayList<>();
        if (windows == null) return out;
        Rect r = new Rect();
        for (AccessibilityWindowInfo w : windows) {
            w.getBoundsInScreen(r);
            AccessibilityNodeInfo root = FreshTree.root(w);
            String pkg = "";
            if (root != null && root.getPackageName() != null) pkg = root.getPackageName().toString();
            else if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) pkg = "com.android.systemui";
            out.add(new Win(windowKind(w.getType()), w.getLayer(), pkg, root != null, r.contains(x, y),
                    w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY));
        }
        return out;
    }

    static String windowsLine(List<Win> wins) {
        if (wins == null || wins.isEmpty()) return "-";
        Win[] a = wins.toArray(new Win[0]);
        java.util.Arrays.sort(a, (p, q) -> Integer.compare(q.layer, p.layer));
        int chosenLayer = Integer.MIN_VALUE;
        for (Win w : a) {
            if (w.contains && !w.overlay && w.layer > chosenLayer) chosenLayer = w.layer;
        }
        StringBuilder b = new StringBuilder();
        for (Win w : a) {
            if (b.length() > 0) b.append(' ');
            b.append('[').append(w.type).append(" L").append(w.layer)
                    .append(" pkg=").append(w.pkg.isEmpty() ? "-" : w.pkg)
                    .append(" read=").append(w.readable ? 1 : 0)
                    .append(" hit=").append(w.contains ? 1 : 0).append(' ');
            if (w.overlay && w.contains) b.append("skipped");
            else if (w.contains && w.layer == chosenLayer) b.append("chosen");
            else if (w.contains) b.append("under");
            else b.append("miss");
            b.append(']');
        }
        return b.toString();
    }

    static String nodeBits(String pkg, String cls, String id, boolean click, boolean check) {
        return "pkg=" + (pkg == null || pkg.isEmpty() ? "-" : pkg)
                + " class=" + (cls == null || cls.isEmpty() ? "-" : cls)
                + " id=" + (id == null || id.isEmpty() ? "-" : id)
                + " click=" + (click ? 1 : 0)
                + " check=" + (check ? 1 : 0);
    }

    static String nodeChain(AccessibilityNodeInfo n) {
        if (n == null) return "none";
        StringBuilder b = new StringBuilder('{').append(nodeBits(n)).append('}');
        AccessibilityNodeInfo p = n.getParent();
        for (int i = 0; p != null && i < 3; i++, p = p.getParent()) {
            b.append(" p").append(i + 1).append('{').append(nodeBits(p)).append('}');
        }
        return b.toString();
    }

    private static String nodeBits(AccessibilityNodeInfo n) {
        return nodeBits(str(n.getPackageName()), str(n.getClassName()), n.getViewIdResourceName(),
                n.isClickable(), n.isCheckable());
    }

    static String hitLine(String tool, String xy, String windows, String element, String hit, String reach, String own,
                          String kind, boolean mustAsk, boolean qsStroke, String must, String mode,
                          boolean pending, boolean listedAllow, boolean session, boolean runRule, boolean took,
                          String why, String outcome) {
        return "tool=" + nz(tool)
                + " xy=" + nz(xy)
                + " windows=" + nz(windows)
                + " element=" + nz(element)
                + " hit=" + nz(hit)
                + " reach=" + nz(reach)
                + " own=" + nz(own)
                + " kind=" + (kind == null ? "" : kind)
                + " mustAsk=" + (mustAsk ? 1 : 0)
                + " qsStroke=" + (qsStroke ? 1 : 0)
                + " must=" + (must == null ? "" : must)
                + " mode=" + (mode == null ? "" : mode)
                + " pending=" + (pending ? 1 : 0)
                + " listedAllow=" + (listedAllow ? 1 : 0)
                + " session=" + (session ? 1 : 0)
                + " runRule=" + (runRule ? 1 : 0)
                + " took=" + (took ? 1 : 0)
                + " why=" + nz(why)
                + " outcome=" + nz(outcome);
    }

    private static String nz(String s) {
        return s == null || s.isEmpty() ? "-" : s;
    }

    static synchronized boolean approvalPending() {
        return approvedAt != 0 && java.util.Objects.equals(approvedFor, who());
    }

    /** The topmost window a tap at (x, y) would land on (Maya's overlay skipped). */
    static AccessibilityWindowInfo windowAt(List<AccessibilityWindowInfo> windows, int x, int y) {
        if (windows == null) return null;
        AccessibilityWindowInfo top = null;
        Rect r = new Rect();
        for (AccessibilityWindowInfo w : windows) {
            // Maya's floating bubble and panel let taps through while a gesture runs (see
            // MayaService.setBubblePassThrough), so what counts is the app underneath
            if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            w.getBoundsInScreen(r);
            if (!r.contains(x, y)) continue;
            if (top == null || w.getLayer() > top.getLayer()) top = w;
        }
        return top;
    }

    /**
     * Package of that window, or systemui when it is unreadable system chrome. Null when the owner cannot be told
     * (an app window with no tree).
     */
    static String windowOwner(AccessibilityWindowInfo w) {
        if (w == null) return null;
        AccessibilityNodeInfo n = FreshTree.root(w);
        if (n != null && n.getPackageName() != null) return n.getPackageName().toString();
        if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) return "com.android.systemui";
        return null;
    }

    /** What a tap at (x, y) would hit: the topmost app window's deepest node there. */
    static AccessibilityNodeInfo nodeAt(List<AccessibilityWindowInfo> windows, int x, int y) {
        AccessibilityWindowInfo top = windowAt(windows, x, y);
        if (top == null) return null;
        AccessibilityNodeInfo n = FreshTree.root(top);
        if (n == null) return null;
        Rect r = new Rect();
        for (int depth = 0; depth < 60; depth++) {
            AccessibilityNodeInfo next = null;
            java.util.List<AccessibilityNodeInfo> parts = FreshTree.underFinger(n);
            for (int i = parts.size() - 1; i >= 0; i--) { // later children draw on top
                AccessibilityNodeInfo ch = parts.get(i);
                if (ch == null || !ch.isVisibleToUser()) continue;
                ch.getBoundsInScreen(r);
                if (r.contains(x, y)) {
                    next = ch;
                    break;
                }
            }
            if (next == null) break;
            n = next;
        }
        return n;
    }

    /** Cap on nodes walked for a safety reach: if it runs out on a settings or buying surface, ask. */
    static final int REACH_LIMIT = 400;

    /**
     * A node the safety walk can see: bounds and flags, no screen text. Tests build these; the live walk uses
     * {@link #reachAt(List, int, int)}.
     */
    static final class Spot {
        final int l, t, r, b;
        boolean vis = true, click, longClick, check, edit, slider, maya;
        String pkg = "", cls = "", id = "", label = "", parentCls = "";
        final java.util.ArrayList<Spot> kids = new java.util.ArrayList<>();

        Spot(int l, int t, int r, int b) {
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
        }

        Spot kid(Spot c) {
            kids.add(c);
            return this;
        }

        boolean contains(int x, int y) {
            return x >= l && x < r && y >= t && y < b;
        }

        boolean pressable() {
            return click || longClick || check || edit || slider;
        }
    }

    static boolean pressable(AccessibilityNodeInfo n) {
        return n != null && (n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable()
                || sliderClass(str(n.getClassName())));
    }

    static Spot pressableAt(Spot n, int x, int y) {
        return pressableAt(n, x, y, new int[]{REACH_LIMIT});
    }

    /**
     * Within one tree, the topmost pressable at (x, y): later children draw on top; an empty or non-pressable
     * branch is see-through. {@code left} counts nodes; 0 or less means the cap was hit.
     */
    static Spot pressableAt(Spot n, int x, int y, int[] left) {
        return pressableAt(n, x, y, left, n);
    }

    static Spot pressableAt(Spot n, int x, int y, int[] left, Spot win) {
        if (n == null || !n.vis || !n.contains(x, y) || left[0] <= 0) return null;
        left[0]--;
        for (int i = n.kids.size() - 1; i >= 0; i--) {
            Spot ch = n.kids.get(i);
            if (ch == null || !ch.vis || !ch.contains(x, y)) continue;
            Spot found = pressableAt(ch, x, y, left, win);
            if (found != null) return found;
            if (left[0] <= 0) return null;
            if (ch.pressable() && !seeThrough(ch, win)) return ch;
        }
        return n.pressable() && !seeThrough(n, win) ? n : null;
    }

    /**
     * Windows from top to bottom: a window with nothing pressable at the point does not hide the one below,
     * unless it is Maya's own.
     */
    static Spot reachWindows(List<Spot> topFirst, int x, int y) {
        if (topFirst == null) return null;
        int[] left = {REACH_LIMIT};
        for (Spot w : topFirst) {
            if (w == null || !w.contains(x, y)) continue;
            Spot found = pressableAt(w, x, y, left);
            if (found != null) return found;
            if (left[0] <= 0) return w.maya || reachCappedAsks(null, w.pkg) ? w : null;
            if (w.maya) return null;
        }
        return null;
    }

    /**
     * What a press at (x, y) could reach for the safety check: the first pressable under the finger, looking
     * through empty layers. nodeAt still returns the deepest last child for TapMemory.
     */
    static AccessibilityNodeInfo reachAt(List<AccessibilityWindowInfo> windows, int x, int y) {
        if (windows == null) return null;
        AccessibilityWindowInfo[] list = windows.toArray(new AccessibilityWindowInfo[0]);
        java.util.Arrays.sort(list, (a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
        int[] left = {REACH_LIMIT};
        Rect r = new Rect();
        Hit note = current();
        for (AccessibilityWindowInfo w : list) {
            if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            w.getBoundsInScreen(r);
            if (!r.contains(x, y)) continue;
            AccessibilityNodeInfo root = FreshTree.root(w);
            if (root == null) {
                if (isMayaWindow(w)) {
                    if (note != null) note.reachCapped = false;
                    return null;
                }
                continue;
            }
            AccessibilityNodeInfo found = pressableAt(root, x, y, left);
            if (found != null) return found;
            if (left[0] <= 0) {
                if (note != null) note.reachCapped = true;
                String pkg = windowOwner(w);
                return reachCappedAsks(MayaService.get(), pkg) ? root : null;
            }
            if (isMaya(root)) return null;
        }
        return null;
    }

    private static AccessibilityNodeInfo pressableAt(AccessibilityNodeInfo n, int x, int y, int[] left) {
        Rect win = new Rect();
        if (n != null) n.getBoundsInScreen(win);
        return pressableAt(n, x, y, left, win);
    }

    private static AccessibilityNodeInfo pressableAt(AccessibilityNodeInfo n, int x, int y, int[] left, Rect win) {
        if (n == null || left[0] <= 0) return null;
        if (!n.isVisibleToUser()) return null;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (!r.contains(x, y)) return null;
        left[0]--;
        java.util.List<AccessibilityNodeInfo> parts = FreshTree.underFinger(n);
        for (int i = parts.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo ch = parts.get(i);
            if (ch == null) continue;
            AccessibilityNodeInfo found = pressableAt(ch, x, y, left, win);
            if (found != null) return found;
            if (left[0] <= 0) return null;
            if (pressable(ch) && !seeThrough(ch, win)) {
                ch.getBoundsInScreen(r);
                if (r.contains(x, y) && ch.isVisibleToUser()) return ch;
            }
        }
        return pressable(n) && !seeThrough(n, win) ? n : null;
    }

    /** A full-window click catcher (QS editor's root View): not a button, tile or dialog. */
    static boolean seeThroughClass(String cls) {
        return cls != null && "android.view.view".equals(cls.toLowerCase(Locale.ROOT));
    }

    /** Unlabeled layer over most of the window: look through it. A labelled button or dialog still ends. */
    static boolean seeThrough(Spot n, Spot win) {
        if (n == null) return false;
        if (seeThroughClass(n.cls)) return true;
        if (n.label != null && !n.label.trim().isEmpty()) return false;
        return coversMost(n, win);
    }

    static boolean seeThrough(AccessibilityNodeInfo n, Rect win) {
        if (n == null) return false;
        if (seeThroughClass(str(n.getClassName()))) return true;
        if (ownLabel(n)) return false;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return coversMost(r, win);
    }

    private static boolean ownLabel(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) return true;
        CharSequence d = n.getContentDescription();
        if (d != null && d.length() > 0) return true;
        CharSequence p = n.getPaneTitle();
        return p != null && p.length() > 0;
    }

    static boolean coversMost(Spot n, Spot win) {
        if (n == null || win == null) return false;
        long a = (long) (n.r - n.l) * (n.b - n.t);
        long w = (long) (win.r - win.l) * (win.b - win.t);
        return w > 0 && a * 5 >= w * 4;
    }

    static boolean coversMost(Rect n, Rect win) {
        if (n == null || win == null) return false;
        long a = (long) n.width() * n.height();
        long w = (long) win.width() * win.height();
        return w > 0 && a * 5 >= w * 4;
    }

    /**
     * Node limit reached: ask on settings, banking/payment, and a browser or shop where a buying control was
     * seen in the last 60 s or none could be ruled out because the search was cut.
     */
    static boolean reachCappedAsks(android.content.Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (settingsNamed(pkg)) return true;
        if (buyingUnread(c, pkg)) return true;
        return shopOrBrowser(pkg);
    }

    static boolean shopOrBrowser(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (p.contains("chrome") || p.contains("firefox") || p.contains("browser") || p.contains("sbrowser")
                || p.contains("opera") || p.contains("brave")) return true;
        return p.contains("shop") || p.contains("store") || p.contains("amazon") || p.contains("ebay")
                || p.contains("flipkart") || p.contains("walmart") || p.contains("myntra") || p.contains("vending");
    }

    private static boolean isMayaWindow(AccessibilityWindowInfo w) {
        String pkg = windowOwner(w);
        return pkg != null && pkg.equals(BuildInfo.class.getPackage().getName());
    }

    /** Is this Maya's own UI (its screens, the bubble, its approval card)? */
    static boolean isMaya(AccessibilityNodeInfo n) {
        return n != null && n.getPackageName() != null
                && BuildInfo.class.getPackage().getName().contentEquals(n.getPackageName());
    }

    /**
     * Must the agent keep out of this node? All of Maya's UI, unless the user turned on "Let agents tap Maya's
     * screens"; even then the protected parts (Ui.protect: approval cards, App permissions, the developer
     * switches) stay off-limits. The bubble and its card are overlays that taps never land on (see nodeAt).
     */
    static boolean offLimits(android.content.Context c, AccessibilityNodeInfo n) {
        if (!isMaya(n)) return false;
        if (!Prefs.agentsTapMaya(c)) return true;
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 60; i++) {
            if (cur.getExtras().getBoolean(Ui.PROTECTED, false)) return true;
            if (cur.getWindow() != null && cur.getWindow().getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return true;
            cur = cur.getParent();
        }
        return false;
    }

    // ------------------------------------------------------------ keys that only erase typed characters

    /** The phone's own calculator, clock and dialer apps, where the key may stand away from the digits. */
    private static final java.util.Set<String> PAD_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.google.android.calculator", "com.android.calculator2", "com.sec.android.app.popupcalculator", "com.coloros.calculator",
            "com.miui.calculator", "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
            "com.coloros.alarmclock", "com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.oneplus.dialer"));
    /** The id of a backspace key, or of the x in a search box. */
    private static final Pattern ERASE_ID = Pattern.compile("(?i)[:/_](?:backspace|(?:keypad|dialpad|numpad|pinpad|pin_pad)(?:_(?:btn|button|key))*_(?:del|delete|clear)"
            + "|clear_(?:text|search|query|input)|(?:search|text|query)(?:_(?:box|bar|view|src|field|input|edit|text))*_(?:clear|close))(?:_(?:btn|button|icon|key|view))*$");
    /** What may follow the word on such a key ("Delete", "Delete digit"). */
    private static final Pattern ERASED = Pattern.compile("(?iu)[^\\p{L}]*(?:(?:last )?(?:digit|character|text|input|search text|key|button)[^\\p{L}]*)?");
    private static final Pattern NOT_ERASED = Pattern.compile("(?i)uninstall|factory|trash|bin|data|storage");
    private static final Pattern KEY_ID = Pattern.compile("(?i)(?:(?:btn|button|key|digits?|dialpad|keypad|pad|timer|setup) )*delete");
    private static final Pattern DIGIT_KEY = Pattern.compile("(\\p{Nd})[\\s,+\\p{Lu}]*");

    /** Does this delete label sit on a key that erases typed characters? id: the button's; keys: the keys around it. */
    static boolean erasesTyping(String label, String id, java.util.Collection<String> keys, boolean keyboard) {
        java.util.regex.Matcher m = DELETE.matcher(label);
        if (!KEY_ID.matcher(label).matches()
                && !(m.find() && !NOT_ERASED.matcher(m.group(1)).find() && ERASED.matcher(label.substring(m.end())).matches())) return false;
        if (id != null && ERASE_ID.matcher(id).find()) return true;
        java.util.Set<Integer> digits = new java.util.HashSet<>();
        java.util.Set<String> single = new java.util.HashSet<>();
        for (String k : keys) {
            java.util.regex.Matcher d = DIGIT_KEY.matcher(k);
            if (d.matches()) digits.add(Character.digit(d.group(1).charAt(0), 10));
            if (k.codePointCount(0, k.length()) == 1) single.add(k);
        }
        return digits.size() == 10 || keyboard && single.size() >= 10; // (a calendar has no 0)
    }

    private static boolean erasesTyping(AccessibilityNodeInfo n, String label) {
        AccessibilityNodeInfo button = pressed(n);
        AccessibilityWindowInfo w = n.getWindow();
        boolean keyboard = w != null && w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD;
        int up = keyboard || PAD_APPS.contains(String.valueOf(n.getPackageName())) ? 40 : 3; // elsewhere only right beside the digits
        AccessibilityNodeInfo around = button;
        for (AccessibilityNodeInfo p = button.getParent(); up > 0 && p != null; p = p.getParent(), up--) around = p;
        java.util.List<String> keys = new java.util.ArrayList<>();
        keys(around, false, keys, new int[]{600});
        return erasesTyping(label, button.getViewIdResourceName(), keys, keyboard);
    }

    /** The words of what can be pressed in there. */
    private static void keys(AccessibilityNodeInfo n, boolean inButton, java.util.List<String> out, int[] left) {
        if (n == null || left[0]-- <= 0 || !n.isVisibleToUser()) return;
        boolean button = inButton || n.isClickable();
        if (button) for (CharSequence s : new CharSequence[]{n.getText(), n.getContentDescription()}) if (s != null) out.add(s.toString().trim());
        for (int i = 0; i < n.getChildCount(); i++) keys(n.getChild(i), button, out, left);
    }

    /**
     * The risky label of what would be tapped (the node, the button it belongs to, and that button's own
     * labels), or null when it looks harmless.
     */
    static String riskyLabel(AccessibilityNodeInfo n) {
        String l = riskyWord(n);
        return l != null && must(l, false) == Must.DELETE && erasesTyping(n, l) ? null : l;
    }

    private static String riskyWord(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++) {
            String hit = risky(cur);
            if (hit != null) return hit;
            if (cur.isClickable()) {
                for (int c = 0; c < Math.min(cur.getChildCount(), 6); c++) { // an icon button's label child
                    AccessibilityNodeInfo ch = cur.getChild(c);
                    String h = ch == null ? null : risky(ch);
                    if (h != null) return h;
                }
                break; // the button itself: don't look at its surroundings
            }
            cur = cur.getParent();
        }
        return null;
    }

    private static boolean buttonSize(String s) {
        return !s.isEmpty() && (s.length() <= 30 && s.split("\\s+").length <= 4 || PAY_AMOUNT.matcher(s).find());
    }

    /** A web page's button label (the background browser, see BrowserTools), when it's a risky one; else null. */
    static String riskyText(String label) {
        if (label == null) return null;
        String s = label.trim();
        // as for a button on the phone: starts with the word and is short
        if (!buttonSize(s)) return null;
        return RISKY.matcher(s).find() ? s : null;
    }

    /** A web page button Buddy's own rule counts as sending ("Reply all" too). */
    static boolean sendsText(String label) {
        String l = riskyText(label);
        return l != null && SEND.matcher(l).find();
    }

    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)(?:https?://\\S+|[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+(?::\\d+)?(?:[/?#]\\S*)?)");

    /** Typed in a browser's own bar, this only opens a page. */
    static boolean webAddress(String text) {
        return text != null && WEB_ADDRESS.matcher(text.trim()).matches();
    }

    /**
     * The same, or words to look up: they go to a search engine, to no one else. Only in the address bar itself (id:
     * the field's), and not a line that is code or opens an app.
     */
    static boolean barSearch(String text, String id) {
        return webAddress(text) || id != null && ADDRESS_BAR.matcher(id.substring(id.indexOf('/') + 1)).find() && text != null && !text.trim().isEmpty() && text.length() <= 200 && text.indexOf('\n') < 0
                && !NOT_LOOKED_UP.matcher(text).find();
    }

    private static final Pattern NOT_LOOKED_UP = Pattern.compile("(?i)^\\s*(?:[a-z][a-z0-9+.-]*:\\S"
            + "|(?:javascript|data|intent|tel|sms|smsto|mailto|file|content|market|upi)\\s*:)");
    private static final Pattern ADDRESS_BAR = Pattern.compile("(?i)(?:^|_)url(?:_|$)|omni(?:box|bar)|(?:location|address)_?bar|search_?(?:box|bar)");
    private static final Pattern URL_BAR = Pattern.compile("(?i)(?:^|_)url(?:_|$)|omni(?:box|bar)|(?:location|address)_?bar");

    /** True when viewId names a browser's URL/address bar (never a web page's or app's message box). */
    static boolean isUrlBarId(String viewId) {
        if (viewId == null) return false;
        return URL_BAR.matcher(viewId.substring(viewId.indexOf('/') + 1)).find();
    }

    /** A web page button's id, name or test id says it sends, pays, buys or deletes ("pay-button"). */
    static boolean riskyId(String ids) {
        if (ids == null) return false;
        java.util.regex.Matcher m = RISKY_ID.matcher("_" + ids.toLowerCase(Locale.ROOT).replace(' ', '_'));
        while (m.find()) if (!"submit".equals(m.group(1))) return true; // on the web, every form's button is "submit"
        return false;
    }

    private static String risky(AccessibilityNodeInfo n) {
        for (CharSequence cs : new CharSequence[]{n.getText(), n.getContentDescription(), n.getTooltipText()}) {
            if (cs == null) continue;
            String s = cs.toString().trim();
            // a button label ("Send", "Pay now", "Delete chat"): starts with the word and is short, so a chat
            // preview like "Sarah, the audio call ended" isn't mistaken for a Call button
            if (!buttonSize(s)) continue;
            if (RISKY.matcher(s).find()) return s;
        }
        String id = n.getViewIdResourceName();
        if (id != null && RISKY_ID.matcher(id.toLowerCase(Locale.ROOT)).find()) {
            return id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
        }
        return null;
    }
}
