import { ref, computed, watch } from "vue";
import { request } from "./api";

export function useOrderQuote(dialog, form, message, expired) {
  const quote = ref(null);
  const selection = computed(() => {
    if (dialog.value?.op !== "order") return null;
    const v = form.value;
    return Object.fromEntries(
      ["child", "product", "slot", "pass_id", "coupon", "offer_id"]
        .filter((key) => v[key])
        .map((key) => [key, String(v[key])]),
    );
  });
  watch(
    selection,
    (input, previous, onCleanup) => {
      quote.value = null;
      if (!input) return;
      message.value = "";
      let current = true;
      const timer = setTimeout(async () => {
        try {
          const result = await request("orders/quotes", input);
          if (current) quote.value = result;
        } catch (e) {
          if (!current) return;
          if (e.status === 401) expired(e);
          else message.value = e.message;
        }
      }, 120);
      onCleanup(() => {
        current = false;
        clearTimeout(timer);
      });
    },
    { flush: "sync" },
  );
  return { quote, selection };
}
