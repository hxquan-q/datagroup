import { describe, expect, it, vi } from "vitest";
import { handleDockLaunch } from "../dockLaunch";

describe("assistant dock launch routing", () => {
  it("notifies and keeps current request uninterrupted when assistant is busy even while dock is collapsed", () => {
    const setOpen = vi.fn();
    const openReading = vi.fn();
    const setPending = vi.fn();
    const runLaunch = vi.fn();
    const notifyBusy = vi.fn();

    const outcome = handleDockLaunch(
      { prompt: "fix log B", startNew: true },
      {
        isBusy: () => true,
        isOpen: () => false,
        setOpen,
        openReading,
        setPending,
        runLaunch,
        notifyBusy,
      },
    );

    expect(outcome).toBe("busy");
    expect(notifyBusy).toHaveBeenCalledOnce();
    expect(setOpen).toHaveBeenCalledWith(true);
    expect(openReading).toHaveBeenCalledOnce();
    expect(setPending).toHaveBeenCalledWith(null);
    expect(runLaunch).not.toHaveBeenCalled();
  });

  it("queues launch and opens dock when idle and collapsed, and runs immediately when already open", () => {
    const setOpen = vi.fn();
    const setPending = vi.fn();
    const runLaunch = vi.fn();
    const notifyBusy = vi.fn();

    expect(
      handleDockLaunch(
        { prompt: "fix log A", startNew: true },
        {
          isBusy: () => false,
          isOpen: () => false,
          setOpen,
          openReading: vi.fn(),
          setPending,
          runLaunch,
          notifyBusy,
        },
      ),
    ).toBe("queued");
    expect(setPending).toHaveBeenCalledWith({ prompt: "fix log A", startNew: true });
    expect(setOpen).toHaveBeenCalledWith(true);

    expect(
      handleDockLaunch(
        { prompt: "fix log B", startNew: true },
        {
          isBusy: () => false,
          isOpen: () => true,
          setOpen,
          openReading: vi.fn(),
          setPending,
          runLaunch,
          notifyBusy,
        },
      ),
    ).toBe("started");
    expect(runLaunch).toHaveBeenCalledWith({ prompt: "fix log B", startNew: true });
    expect(notifyBusy).not.toHaveBeenCalled();
  });
});
