import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";

const mocks = vi.hoisted(() => ({
  clearQueryCache: vi.fn(),
  routerPush: vi.fn(),
  apiLogin: vi.fn(),
  apiMe: vi.fn(),
  toastError: vi.fn(),
}));

vi.mock("vue-sonner", () => ({ toast: { error: mocks.toastError } }));

vi.mock("~/plugins/query", () => ({
  queryClient: { clear: mocks.clearQueryCache },
}));

vi.mock("vue-router", () => ({
  useRouter: () => ({ push: mocks.routerPush }),
}));

vi.mock("~/api/auth", () => ({
  login: mocks.apiLogin,
  me: mocks.apiMe,
}));

import { ApiError } from "~/api/error";
import { useAuthStore } from "../auth";

describe("auth store query cache lifecycle", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    setActivePinia(createPinia());
    vi.stubGlobal("localStorage", {
      getItem: vi.fn(() => null),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    });
  });

  it("clears cached server state before storing a new login token", async () => {
    mocks.apiLogin.mockResolvedValue({ token: "new-token" });
    mocks.apiMe.mockResolvedValue({ id: "u1", name: "alice" });
    const store = useAuthStore();

    await store.login("alice", "password");

    expect(mocks.clearQueryCache).toHaveBeenCalledTimes(1);
    expect(localStorage.setItem).toHaveBeenCalledWith("access_token", "new-token");
  });

  it("clears cached server state on logout", () => {
    const store = useAuthStore();

    store.logout();

    expect(mocks.clearQueryCache).toHaveBeenCalledTimes(1);
    expect(localStorage.removeItem).toHaveBeenCalledWith("access_token");
    expect(mocks.routerPush).toHaveBeenCalledWith("/login");
  });
});

describe("auth store user loading", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    setActivePinia(createPinia());
    vi.stubGlobal("localStorage", {
      getItem: vi.fn(() => "stored-token"),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    });
  });

  it("ends the session when the user request is unauthorized", async () => {
    mocks.apiMe.mockRejectedValue(new ApiError("http", 401, "unauthorized"));
    const store = useAuthStore();

    await store.fetchUser();

    expect(store.isLoggedIn).toBe(false);
    expect(mocks.routerPush).toHaveBeenCalledWith("/login");
  });

  it.each([
    ["a server error", new ApiError("http", 503, "unavailable")],
    ["a network failure", new ApiError("network", 0, "Network Error")],
  ])("keeps the session and reports %s", async (_, error) => {
    mocks.apiMe.mockRejectedValue(error);
    const store = useAuthStore();

    await store.fetchUser();

    expect(store.isLoggedIn).toBe(true);
    expect(localStorage.removeItem).not.toHaveBeenCalled();
    expect(mocks.routerPush).not.toHaveBeenCalled();
    expect(mocks.toastError).toHaveBeenCalledTimes(1);
  });

  it("derives administrator access from the account role", async () => {
    mocks.apiMe.mockResolvedValue({ id: "u1", name: "root", role: "ADMIN" });
    const admin = useAuthStore();
    await admin.fetchUser();
    expect(admin.isAdmin).toBe(true);

    setActivePinia(createPinia());
    mocks.apiMe.mockResolvedValue({ id: "u2", name: "alice", role: "USER" });
    const member = useAuthStore();
    await member.fetchUser();
    expect(member.isAdmin).toBe(false);
  });

  it("stores the token a password change returned and clears the pending-change flag", async () => {
    mocks.apiMe.mockResolvedValue({
      id: "u2",
      name: "alice",
      role: "USER",
      password_change_required: true,
    });
    const store = useAuthStore();
    await store.fetchUser();
    expect(store.user?.password_change_required).toBe(true);

    store.applyPasswordChange("rotated-token");

    expect(store.token).toBe("rotated-token");
    expect(localStorage.setItem).toHaveBeenCalledWith("access_token", "rotated-token");
    expect(store.user?.password_change_required).toBe(false);
    expect(store.isLoggedIn).toBe(true);
  });
});
