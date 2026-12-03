import { describe, expect, it } from "vitest";
import { groupNetworkInterfaces } from "../network-interfaces";

describe("groupNetworkInterfaces", () => {
  it("lists each interface once with every address and its own kind", () => {
    expect(
      groupNetworkInterfaces([
        { name: "loopback_0", kind: "LOOPBACK", address: "::1" },
        { name: "ens5", kind: "LAN", address: "172.16.255.2" },
        { name: "docker0", kind: "CONTAINER", address: "172.17.0.1" },
        { name: "loopback_0", kind: "PUBLIC", address: "115.159.88.252" },
        { name: "ens5", kind: "LINK_LOCAL", address: "fe80::2%ens5" },
      ]),
    ).toEqual([
      {
        name: "loopback_0",
        addresses: [
          { address: "::1", kind: "LOOPBACK" },
          { address: "115.159.88.252", kind: "PUBLIC" },
        ],
      },
      {
        name: "ens5",
        addresses: [
          { address: "172.16.255.2", kind: "LAN" },
          { address: "fe80::2%ens5", kind: "LINK_LOCAL" },
        ],
      },
      { name: "docker0", addresses: [{ address: "172.17.0.1", kind: "CONTAINER" }] },
    ]);
  });
});
