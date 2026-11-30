import type { InterfaceKind, NetworkAccessSettings } from "~/api/network-access";

export function groupNetworkInterfaces(interfaces: NetworkAccessSettings["interfaces"]) {
  const groups = new Map<string, { name: string; kind: InterfaceKind; addresses: string[] }>();
  for (const { name, kind, address } of interfaces) {
    const key = `${kind}:${name}`;
    const group = groups.get(key);
    if (group) {
      group.addresses.push(address);
    } else {
      groups.set(key, { name, kind, addresses: [address] });
    }
  }
  return [...groups.values()];
}
