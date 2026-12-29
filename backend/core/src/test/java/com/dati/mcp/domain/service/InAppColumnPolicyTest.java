package com.dati.mcp.domain.service;

import com.dati.mcp.domain.service.InAppColumnPolicy.Decision;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Columns the in-app assistant may read")
class InAppColumnPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "product_name", "PRODUCT_NAME", "ProductName", "productName", "PRODUCTNAME", "productname", "material_name",
        "item_name", "sku_name", "SKUName", "category_name", "brand_name", "org_name", "OrgName", "organization_name",
        "company_name", "factory_name", "plant_name", "base_name", "site_name", "workshop_name", "line_name",
        "production_line_name", "department_name", "dept_name", "warehouse_name", "equipment_name", "device_name",
        "process_name", "station_name", "project_name", "region_name", "province_name", "city_name", "country_name",
        "store_name", "supplier_name", "vendor_company_name", "promotion_name", "month_name", "day_name",
        "englishproductcategoryname", "departmentgroupname", "EnglishDayNameOfWeek", "StateProvinceName",
        "english_product_name", "product_name_en", "product_name2", "FMaterialName", "erp_org_name", "product_type_name",
        "产品名称", "组织名称", "物料名", "品名", "供应商名称", "主产品名称", "产品中文名称", "部门全称", "MES产品名称"
    })
    @DisplayName("names of business objects are allowed in any table")
    void businessNames(String column) {
        assertThat(InAppColumnPolicy.classify(column)).isEqualTo(Decision.ALLOWED);
        assertThat(InAppColumnPolicy.blocks("customers", column)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "amount", "status", "created_at", "customer_id", "created_by", "region", "产品编码",
        "数量", "客户数", "排名", "用户ID"})
    void columnsThatAreNotNamesAreAllowed(String column) {
        assertThat(InAppColumnPolicy.classify(column)).isEqualTo(Decision.ALLOWED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "user_name", "username", "UserName", "USERNAME", "login_name", "account_name", "employee_name", "staff_name",
        "operator_name", "person_name", "customer_name", "customername", "client_name", "member_name", "contact",
        "contact_name", "manager_name", "owner_name", "inspector_name", "creator_name", "created_by_name", "createdbyname",
        "updated_by_name", "first_name", "last_name", "middle_name", "full_name", "real_name", "nick_name", "nickname",
        "patient_name", "student_name", "driver_name", "surname", "fname",
        "product_manager_name", "productmanagername", "ProductManagerName", "org_owner_name", "orgownername",
        "orgowner_name", "department_contact", "departmentcontact", "line_operator_name", "lineoperatorname",
        "siteusername", "warehouse_users_name", "product_name_updated_by", "customer_company_name", "membership_level_name",
        "姓名", "联系人", "客户名称", "用户名", "产品经理姓名", "产品经理名称", "部门负责人", "操作员", "创建人", "昵称"
    })
    @DisplayName("a person word blocks the column in every table")
    void personWords(String column) {
        assertThat(InAppColumnPolicy.classify(column)).isEqualTo(Decision.BLOCKED);
        assertThat(InAppColumnPolicy.blocks("product", column)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"phone", "product_contact_phone", "supplier_phone_name", "org_email", "company_mail_name",
        "product_token_name", "site_password", "identity_name", "store_bank_card_name", "department_mobile", "org_tel",
        "手机号", "联系电话", "产品邮箱", "邮箱", "身份证", "身份证号", "供应商银行卡", "登录密码", "联系方式"})
    @DisplayName("the other masking rules win over the allowance")
    void otherRulesWin(String column) {
        assertThat(InAppColumnPolicy.classify(column)).isEqualTo(Decision.BLOCKED);
        assertThat(InAppColumnPolicy.blocks("product", column)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"file_name", "product_approval_name", "product_lead_name", "sales_name", "family_name",
        "tournament_id", "xyzproductname", "product_name_checksum", "legal_name", "f_name", "产品审批名称", "签名"})
    @DisplayName("a name whose object is not recognised is blocked")
    void unknownObjects(String column) {
        assertThat(InAppColumnPolicy.blocks("product", column)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "product,false", "products,false", "dim_product,false", "dimproduct,false", "DimProductCategory,false",
        "t_bd_material,false", "product_info,false", "organizations,false", "sys_dept,false", "departmentgroup,false",
        "dim_base,false", "产品表,false", "组织信息,false",
        "customers,true", "users,true", "dimemployee,true", "orders,true", "product_reviews,true", "productreview,true",
        "department_staff,true", "store_visits,true", "attendance_month,true", "base_info,true", "dim_base_info,true", "t_base,true",
        "product_history,true", "groups,true", "员工表,true", "客户,true", "班组,true", ",true"
    })
    @DisplayName("a neutral name is decided by its table")
    void neutralNames(String table, boolean blocked) {
        for (String column : new String[] {"name", "NAME", "display_name", "displayName", "short_name", "name_en", "名称"}) {
            assertThat(InAppColumnPolicy.classify(column)).as(column).isEqualTo(Decision.BY_TABLE);
            assertThat(InAppColumnPolicy.blocks(table, column)).as("%s.%s", table, column).isEqualTo(blocked);
        }
    }

    @Test
    void aMissingColumnNameIsBlocked() {
        assertThat(InAppColumnPolicy.blocks("product", null)).isTrue();
    }
}
