import { useI18n } from "vue-i18n";

/** Names a chat tool in the reader's language; a tool without a translation keeps its raw name. */
export function useAssistantToolLabel() {
  const { t, te } = useI18n();
  return (name: string) => {
    const key = `assistantChat.toolNames.${name}`;
    return te(key) ? t(key) : t("assistantChat.unknownTool", { name });
  };
}
