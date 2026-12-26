import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";

const mocks = vi.hoisted(() => ({
  clearQueryCache: vi.fn(),
  routerPush: vi.fn(),
  routerReplace: vi.fn(),
  apiLogin: vi.fn(),
  apiMe: vi.fn(),
  toastError: vi.fn(),
}));

vi.mock("vue-sonner", () => ({ toast: { error: mocks.toastError } }));

vi.mock("~/plugins/query", () => ({
  queryClient: { clear: mocks.clearQueryCache },
}));

vi.mock("vue-router", () => ({
  useRouter: () => ({ push: mocks.routerPush, replace: mocks.routerReplace }),
}));

vi.mock("~/api/auth", () => ({
  login: mocks.apiLogin,
  me: mocks.apiMe,
}));

import { ApiError } from "~/api/error";
import { useAuthStore } from "~/stores/auth";
import { createRouteGuard } from "../route-guard";

const adminPage = { path: "/datasources", fullPath: "/datasources?q=plant", meta: { admin: true } };
const sharedPage = { path: "/subjects/quality", fullPath: "/subjects/quality", meta: {} };
const loginPage = { path: "/login", fullPath: "/login", meta: {} };
const changePasswordPage = {
  path: "/change-password",
  fullPath: "/change-password",
  meta: {},
};

const guard = () => createRouteGuard({ replace: mocks.routerReplace });
const signIn = () =>
  vi.stubGlobal("localStorage", {
    getItem: vi.fn((key: string) => (key === "access_token" ? "stored-token" : null)),
    setItem: vi.fn(),
    removeItem: vi.fn(),
  });

function deferredUser() {
  let resolve!: (user: { id: string; name: string; role: "ADMIN" | "USER" }) => void;
  const promise = new Promise<{ id: string; name: string; role: "ADMIN" | "USER" }>((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

beforeEach(() => {
  vi.clearAllMocks();
  setActivePinia(createPinia());
});

describe("route guard", () => {
  it("sends visitors without a session to the login page", async () => {
    vi.stubGlobal("localStorage", {
      getItem: vi.fn(() => null),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    });
    await expect(guard()(adminPage)).resolves.toBe("/login");
    await expect(guard()(loginPage)).resolves.toBe(true);
    expect(mocks.apiMe).not.toHaveBeenCalled();
  });

  it("returns signed-in users from the login page to the workspace", async () => {
    signIn();
    await expect(guard()(loginPage)).resolves.toBe("/");
  });

  it("lets an administrator open an admin page", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({ id: "u1", name: "root", role: "ADMIN" });
    await expect(guard()(adminPage)).resolves.toBe(true);
    expect(useAuthStore().isAdmin).toBe(true);
  });

  it("sends a regular user from an admin page to the workspace", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({ id: "u2", name: "alice", role: "USER" });
    await expect(guard()(adminPage)).resolves.toBe("/");
    await expect(guard()(sharedPage)).resolves.toBe(true);
  });

  it("waits for the user when an admin page is refreshed before judging the role", async () => {
    signIn();
    const answer = deferredUser();
    mocks.apiMe.mockReturnValue(answer.promise);
    let settled = false;
    const navigation = guard()(adminPage).then((result) => {
      settled = true;
      return result;
    });
    await Promise.resolve();
    expect(mocks.apiMe).toHaveBeenCalledTimes(1);
    expect(settled).toBe(false);
    expect(mocks.routerPush).not.toHaveBeenCalled();
    answer.resolve({ id: "u1", name: "root", role: "ADMIN" });
    await expect(navigation).resolves.toBe(true);
    expect(mocks.routerPush).not.toHaveBeenCalled();
  });

  it("sends a regular user refreshing an admin page back to the workspace", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({ id: "u2", name: "alice", role: "USER" });
    await expect(guard()(adminPage)).resolves.toBe("/");
  });

  it("does not treat a failed user request as a regular user and offers a retry", async () => {
    signIn();
    mocks.apiMe.mockRejectedValueOnce(new ApiError("http", 503, "unavailable"));
    await expect(guard()(adminPage)).resolves.toBe(false);
    expect(mocks.routerPush).not.toHaveBeenCalled();
    expect(mocks.toastError).toHaveBeenCalledTimes(1);
    const [message, options] = mocks.toastError.mock.calls[0];
    expect(message).toBeTruthy();
    expect(options).toMatchObject({ duration: Infinity });
    expect(typeof options.action.onClick).toBe("function");

    options.action.onClick();
    expect(mocks.routerReplace).toHaveBeenCalledWith(adminPage.fullPath);

    mocks.apiMe.mockResolvedValue({ id: "u1", name: "root", role: "ADMIN" });
    await expect(guard()(adminPage)).resolves.toBe(true);
    expect(mocks.apiMe).toHaveBeenCalledTimes(2);
  });

  it("ends the session when the user request is unauthorized during a reload", async () => {
    signIn();
    mocks.apiMe.mockRejectedValue(new ApiError("http", 401, "unauthorized"));
    await expect(guard()(adminPage)).resolves.toBe(false);
    expect(useAuthStore().isLoggedIn).toBe(false);
    expect(mocks.routerPush).toHaveBeenCalledWith("/login");
    expect(mocks.toastError).not.toHaveBeenCalled();
  });

  it("shares one user request between concurrent navigations", async () => {
    signIn();
    const answer = deferredUser();
    mocks.apiMe.mockReturnValue(answer.promise);
    const first = guard()(adminPage);
    const second = guard()(sharedPage);
    answer.resolve({ id: "u1", name: "root", role: "ADMIN" });
    await expect(Promise.all([first, second])).resolves.toEqual([true, true]);
    expect(mocks.apiMe).toHaveBeenCalledTimes(1);
  });

  it("sends a user who must change the password to the change-password page from any other page", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({
      id: "u2",
      name: "alice",
      role: "USER",
      password_change_required: true,
    });
    await expect(guard()(sharedPage)).resolves.toBe("/change-password");
    await expect(guard()(adminPage)).resolves.toBe("/change-password");
    await expect(guard()(changePasswordPage)).resolves.toBe(true);
    expect(mocks.apiMe).toHaveBeenCalledTimes(1);
  });

  it("sends an administrator who must change the password to the change-password page too", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({
      id: "u1",
      name: "root",
      role: "ADMIN",
      password_change_required: true,
    });
    await expect(guard()(adminPage)).resolves.toBe("/change-password");
  });

  it("sends a regular user who does not need a password change from the change-password page to the account page", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({
      id: "u2",
      name: "alice",
      role: "USER",
      password_change_required: false,
    });
    await expect(guard()(changePasswordPage)).resolves.toBe("/settings/account");
  });

  it("sends an administrator who does not need a password change from the change-password page to the account page", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({
      id: "u1",
      name: "root",
      role: "ADMIN",
      password_change_required: false,
    });
    await expect(guard()(changePasswordPage)).resolves.toBe("/settings/account");
  });

  it("sends a user who must change the password from the login page to the change-password page", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({
      id: "u2",
      name: "alice",
      role: "USER",
      password_change_required: true,
    });
    await guard()(sharedPage);
    await expect(guard()(loginPage)).resolves.toBe("/change-password");
  });

  it("lets the account continue after the password change clears the flag", async () => {
    signIn();
    mocks.apiMe.mockResolvedValue({
      id: "u2",
      name: "alice",
      role: "USER",
      password_change_required: true,
    });
    await expect(guard()(sharedPage)).resolves.toBe("/change-password");

    useAuthStore().applyPasswordChange("rotated-token");

    await expect(guard()(sharedPage)).resolves.toBe(true);
    await expect(guard()(loginPage)).resolves.toBe("/");
  });

  it("sends visitors without a session from the change-password page to the login page", async () => {
    vi.stubGlobal("localStorage", {
      getItem: vi.fn(() => null),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    });
    await expect(guard()(changePasswordPage)).resolves.toBe("/login");
    expect(mocks.apiMe).not.toHaveBeenCalled();
  });
});
