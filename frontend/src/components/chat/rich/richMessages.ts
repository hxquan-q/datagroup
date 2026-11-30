import { useI18n } from "vue-i18n";

const richMessages = {
  en: {
    outline: "On this answer",
    preview: "Preview",
    source: "Source",
    artifact: "{language} artifact",
    previewNote: "Scripts and external resources are blocked in the preview.",
    copy: "Copy source",
    copied: "Copied",
    copyFailed: "Could not copy to clipboard",
    download: "Download source",
    close: "Close preview",
  },
  zh: {
    outline: "本条回答的目录",
    preview: "预览",
    source: "源码",
    artifact: "{language} 预览文件",
    previewNote: "预览不会运行脚本或加载外部资源。",
    copy: "复制源码",
    copied: "已复制",
    copyFailed: "无法复制到剪贴板",
    download: "下载源码",
    close: "关闭预览",
  },
};

export function useRichMessages() {
  const { locale, t: richT } = useI18n<
    { message: typeof richMessages.en },
    keyof typeof richMessages
  >({
    useScope: "local",
    messages: richMessages,
  });
  return { locale, richT };
}
