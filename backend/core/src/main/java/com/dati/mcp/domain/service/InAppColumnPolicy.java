package com.dati.mcp.domain.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides which columns the in-app assistant may read and show. Phones, e-mail, ID numbers, bank cards and secrets
 * are always blocked. A name is allowed only when every word of the column is known and one of them is a business
 * object, so a person word or an unknown word blocks it. A name that does not say whose it is follows its table.
 */
public final class InAppColumnPolicy {
    enum Decision { ALLOWED, BLOCKED, BY_TABLE }

    /** Objects whose names are ordinary business data. */
    private static final Set<String> BUSINESS = Set.of(
        "product", "material", "mat", "item", "sku", "spu", "goods", "part", "component", "bom", "model",
        "category", "subcategory", "brand", "org", "organization", "organisation", "company", "corporation",
        "enterprise", "subsidiary", "factory", "plant", "base", "site", "workshop", "line", "department", "dept",
        "division", "warehouse", "storehouse", "location", "equipment", "device", "machine", "mold", "tool",
        "process", "station", "workstation", "project", "region", "area", "province", "state", "city", "county",
        "district", "country", "territory", "store", "shop", "supplier", "vendor", "manufacturer", "promotion",
        "unit", "uom", "currency", "defect", "year", "quarter", "month", "week", "weekday", "day",
        "产品", "成品", "半成品", "物料", "物品", "商品", "货品", "材料", "品", "料", "规格", "型号", "品类", "类目",
        "品牌", "组织", "机构", "公司", "企业", "工厂", "基地", "厂区", "车间", "产线", "生产线", "线体", "部门", "科室",
        "事业部", "仓库", "库位", "货位", "设备", "机台", "模具", "工序", "工艺", "工位", "工站", "站点", "项目", "区域",
        "地区", "省份", "省", "城市", "市", "区县", "国家", "门店", "店铺", "供应商", "供货商", "厂商", "厂家", "制造商",
        "促销", "活动", "单位", "币种", "缺陷", "月份", "星期");

    /** Words that describe a name without saying whose it is. */
    private static final Set<String> NEUTRAL = Set.of(
        "name", "f", "en", "cn", "zh", "eng", "chn", "english", "chinese", "french", "spanish", "display", "short",
        "abbr", "alias", "local", "localized", "type", "group", "class", "level", "code", "series", "spec", "main",
        "sub", "parent", "root", "top", "source", "target", "default", "standard", "current", "original", "of",
        "production", "erp", "mes", "wms", "sap", "sys",
        "名称", "名字", "名", "全名", "全称", "简称", "别名", "中文", "英文", "类型", "类别", "分类", "种类", "等级", "级别",
        "分组", "系列", "编码", "代码", "主", "子", "父", "父级", "上级", "一级", "二级", "三级", "所属", "生产", "来源",
        "目标", "默认", "标准", "当前", "原");

    /** Words of table names that say nothing about the rows. */
    private static final Set<String> TABLE_WORDS = Set.of(
        "t", "tb", "tbl", "tab", "v", "dim", "dw", "dwd", "dws", "dwm", "ods", "ads", "bd", "md", "bas", "basic",
        "info", "master", "list", "data", "dict", "new", "表", "信息", "档案", "基础", "主数据", "资料", "维度", "维");

    private static final Pattern NAME = Pattern.compile("(?i)name|contact");
    private static final Pattern CHINESE_NAME = Pattern.compile("姓名|名称|名字|全名|昵称|全称|简称|别名|签名|联系人|联络人"
        + "|(?<!排)名(?!\\p{IsHan})|姓(?!\\p{IsHan})|(人|员|者|经理|主管|领导)(?!\\p{IsHan}|_?[A-Za-z])");
    private static final Pattern CHINESE_PROTECTED = Pattern.compile(
        "手机|电话|联系方式|邮箱|邮件|电邮|身份证|证件|银行卡|银行账|卡号|密码|口令|密钥|令牌");
    /** Splits snake_case, camelCase and Chinese text; letters of other scripts stay unknown words. */
    private static final Pattern WORD = Pattern.compile("\\p{IsHan}+|[A-Z]+(?![a-z])|[A-Z]?[a-z]+|[^\\P{L}A-Za-z\\p{IsHan}]+");
    /** The field prefix of ERP tables, as in FName or FCreateTime; a lower-case fname is a first name. */
    private static final Pattern FIELD_PREFIX = Pattern.compile("F[A-Z][a-z].*");

    private InAppColumnPolicy() {
    }

    /** Whether the in-app assistant must not read or show a column of the given table. */
    public static boolean blocks(String table, String column) {
        return switch (classify(column)) {
            case ALLOWED -> false;
            case BLOCKED -> true;
            case BY_TABLE -> !isBusinessTable(table);
        };
    }

    /** Whether the column holds a phone, e-mail, ID number, bank card or secret, whatever its table. */
    static boolean isProtected(String column) {
        return column == null || DataMasker.isSensitiveBesidesNames(column) || CHINESE_PROTECTED.matcher(column).find();
    }

    static Decision classify(String column) {
        if (isProtected(column)) {
            return Decision.BLOCKED;
        }
        if (!NAME.matcher(column).find() && !CHINESE_NAME.matcher(column).find()) {
            return Decision.ALLOWED;
        }
        var words = words(column, false);
        if (words == null) {
            return Decision.BLOCKED;
        }
        if (words.stream().anyMatch(BUSINESS::contains)) {
            return Decision.ALLOWED;
        }
        return words.contains("f") && !FIELD_PREFIX.matcher(column).matches() ? Decision.BLOCKED : Decision.BY_TABLE;
    }

    private static boolean isBusinessTable(String table) {
        var words = table == null ? null : words(table, true);
        // "base" in a table name usually means a base table, not a production base; only dim_base is clear.
        return words != null && (words.equals(List.of("dim", "base"))
            || words.stream().anyMatch(word -> BUSINESS.contains(word) && !"base".equals(word)));
    }

    /** The known words of an identifier, or null when any part of it is unknown. */
    private static List<String> words(String identifier, boolean table) {
        var found = new ArrayList<String>();
        var parts = WORD.matcher(identifier);
        while (parts.find()) {
            String part = parts.group().toLowerCase(Locale.ROOT);
            var known = split(part, table);
            if (known == null) {
                known = singular(part, table);
            }
            if (known == null) {
                return null;
            }
            found.addAll(known);
        }
        return found;
    }

    private static List<String> singular(String word, boolean table) {
        if (word.endsWith("ies")) {
            return split(word.substring(0, word.length() - 3) + "y", table);
        }
        var known = word.endsWith("s") ? split(word.substring(0, word.length() - 1), table) : null;
        return known == null && word.endsWith("es") ? split(word.substring(0, word.length() - 2), table) : known;
    }

    /** Covers a word completely with known words, as in englishproductcategoryname; null when that is impossible. */
    private static List<String> split(String word, boolean table) {
        return known(word, table) ? List.of(word) : split(word, 0, table, new HashSet<>());
    }

    private static List<String> split(String word, int start, boolean table, Set<Integer> dead) {
        if (start == word.length()) {
            return List.of();
        }
        if (!dead.add(start)) {
            return null;
        }
        for (int end = word.length(); end > start; end--) {
            String head = word.substring(start, end);
            // Abbreviations are only read as separate words; inside a longer word they match by accident.
            boolean readable = head.length() > 2 || head.charAt(0) > 'z' || "of".equals(head);
            if (readable && !"mat".equals(head) && known(head, table)) {
                var tail = split(word, end, table, dead);
                if (tail != null) {
                    var all = new ArrayList<String>();
                    all.add(head);
                    all.addAll(tail);
                    return all;
                }
            }
        }
        return null;
    }

    private static boolean known(String word, boolean table) {
        return BUSINESS.contains(word) || NEUTRAL.contains(word) || table && TABLE_WORDS.contains(word);
    }
}
