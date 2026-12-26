import { ref, computed } from "vue";
import { menus, visible } from "./model";
import { request, locked, session } from "./api";

const sections = {
  选课: "ENROLLMENT",
  候补: "ENROLLMENT",
  排课: "SCHEDULE",
  课表: "RESOURCES",
  排班: "RESOURCES",
  课程: "RESOURCES",
  场地: "RESOURCES",
  教练: "COACHES",
  账号: "ACCOUNT",
  家庭: "HOUSEHOLD",
  学员: "ROSTER",
  隐私: "PRIVACY",
  成长: "TEACHING",
  任务: "TEACHING",
  需求: "REQUESTS",
  统计: "STATISTICS",
  权限: "POLICIES",
  注销审核: "CLOSURES",
  优惠: "OFFERS",
  客服: "SUPPORT",
  口碑: "REVIEWS",
  结算: "PAYROLL",
  收支: "FINANCE",
  对账: "FINANCE",
  监控: "MONITOR",
};

const tabs = (context) =>
  menus[context.me?.role]
    ?.split(" ")
    .filter((name) => visible(context, name)) || [];

export function useWorkspace() {
  const data = ref({});
  const page = ref("");
  const menu = computed(() => tabs(data.value));
  const switching = ref(false);
  let generation = 0;

  function clear() {
    ++generation;
    switching.value = false;
    data.value = {};
    page.value = "";
  }

  // A late response must not restore the previous tab or a logged-out identity.
  async function refresh(target = page.value) {
    const token = ++generation;
    const read = async (section) => {
      let result;
      try {
        result = await request("workspace?section=" + section + "&paged=true");
      } catch (error) {
        if (token === generation) throw error;
        return;
      }
      if (token !== generation) return;
      if (
        (locked && result.me.role !== locked) ||
        (data.value.me &&
          (result.me.id !== data.value.me.id ||
            result.me.role !== data.value.me.role))
      ) {
        session();
        clear();
        throw new Error("身份已切换，请重新登录");
      }
      return result;
    };
    let result = await read(sections[target] || "SESSION");
    if (!result) return false;
    const allowed = tabs(result);
    if (!allowed.includes(target)) {
      target = result.closure?.[0]?.state === "REQUEST" ? "隐私" : allowed[0];
      if (sections[target]) {
        const initial = result.me;
        result = await read(sections[target]);
        if (!result) return false;
        if (
          initial.id !== result.me.id ||
          initial.role !== result.me.role ||
          !tabs(result).includes(target)
        )
          throw new Error("登录权限已变更，请重新登录");
      }
    }
    data.value = {
      campuses: [],
      coaches: [],
      venues: [],
      products: [],
      children: [],
      ...result,
    };
    page.value = target;
    return true;
  }

  async function navigate(tab) {
    switching.value = true;
    const pending = refresh(tab);
    const token = generation;
    try {
      return await pending;
    } finally {
      if (token === generation) switching.value = false;
    }
  }

  return { data, page, menu, clear, refresh, switching, navigate };
}
