import type { InterfaceKind, NetworkAccessSettings } from "~/api/network-access";

export interface NetworkInterfaceGroup {
  name: string;
  addresses: { address: string; kind: InterfaceKind }[];
}

/** Groups addresses by interface name; interfaces and their addresses keep first-seen order. */
export function groupNetworkInterfaces(
  interfaces: NetworkAccessSettings["interfaces"],
): NetworkInterfaceGroup[] {
  const groups = new Map<string, NetworkInterfaceGroup>();
  for (const { name, kind, address } of interfaces) {
    const group = groups.get(name);
    if (group) {
      group.addresses.push({ address, kind });
    } else {
      groups.set(name, { name, addresses: [{ address, kind }] });
    }
  }
  return [...groups.values()];
}
