import { describe, expect, it } from "vitest";
import { groupNetworkInterfaces } from "../network-interfaces";

describe("groupNetworkInterfaces", () => {
  it("groups addresses without losing their interface type or display order", () => {
    expect(
      groupNetworkInterfaces([
        { name: "ens5", kind: "LAN", address: "172.16.255.2" },
        { name: "docker0", kind: "CONTAINER", address: "172.17.0.1" },
        { name: "ens5", kind: "LAN", address: "fe80::2%ens5" },
        { name: "ens5", kind: "LOOPBACK", address: "::1" },
      ]),
    ).toEqual([
      { name: "ens5", kind: "LAN", addresses: ["172.16.255.2", "fe80::2%ens5"] },
      { name: "docker0", kind: "CONTAINER", addresses: ["172.17.0.1"] },
      { name: "ens5", kind: "LOOPBACK", addresses: ["::1"] },
    ]);
  });
});
