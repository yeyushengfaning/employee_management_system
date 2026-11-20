package com.yeyu.agent;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SqlGuard {

    private static final String CURRENT_DB = "ems";
    private static final Set<String> ALLOWED_TABLES   = Set.of("emp", "dept", "emp_expr", "operate_log");
    private static final Set<String> FORBIDDEN_COLUMNS = Set.of("password", "phone", "username");
    private static final long MAX_ROWS = 100;

//    “不理解的东西一律拒绝”比“理解一半然后放行”安全得多。
    public static String check(String raw) {
        String sql = raw.strip();
        // 有尾分号就去掉（模型经常带，尤其是重试时）
        if (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).strip();
        }
        // 去掉尾分号后还残留分号，说明是多条语句
        if (sql.contains(";")) {
            throw new IllegalArgumentException("不允许多条语句");
        }

        // ① 语法：解析失败即拒
        Statement stmt;
        try {
            stmt = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            throw new IllegalArgumentException("SQL 解析失败：" + e.getMessage().split("\n")[0]);
        }

        // ② 结构：必须是单条普通 SELECT
        if (!(stmt instanceof PlainSelect ps)) {
            throw new IllegalArgumentException("只允许单条 SELECT，实际是 " + stmt.getClass().getSimpleName());
        }

        // ③a CTE：WITH t AS (...) SELECT ...
        List<WithItem> withItems = ps.getWithItemsList();
        if (withItems != null && !withItems.isEmpty()) {
            throw new IllegalArgumentException("不支持 CTE（WITH 子句）");
        }

        // ③b 派生表：FROM (SELECT ...) t
        FromItem from = ps.getFromItem();
        if (from == null) {
            // 无 FROM 的纯常量查询，如 SELECT '该问题无法用现有数据回答' AS message
            // 没有表可查，天然安全，放行
        } else if (!(from instanceof Table)) {
            throw new IllegalArgumentException("不支持派生表：" + from);
        }

        // ③c 表达式里的子查询（标量 / IN / EXISTS / HAVING 里的 SELECT）
        boolean[] nested = {false};
        ExpressionVisitorAdapter probe = new ExpressionVisitorAdapter();
        probe.setSelectVisitor(new SelectVisitorAdapter() {
            @Override
            public void visit(PlainSelect inner) {
                nested[0] = true;
            }
        });
        for (SelectItem<?> item : ps.getSelectItems()) {
            if (item.getExpression() != null) item.getExpression().accept(probe);
        }
        if (ps.getWhere()  != null) ps.getWhere().accept(probe);
        if (ps.getHaving() != null) ps.getHaving().accept(probe);
        if (nested[0]) {
            throw new IllegalArgumentException("不支持子查询");
        }


        // ④ 表名：归一化 + 白名单
        for (String rawName : new TablesNamesFinder().getTableList(stmt)) {
            String table = normalizeTable(rawName);
            if (!ALLOWED_TABLES.contains(table)) {
                throw new IllegalArgumentException("不允许访问表 " + rawName);
            }
        }

        // ⑤ 列：敏感列黑名单
        for (String col : collectColumns(ps)) {
            if (FORBIDDEN_COLUMNS.contains(col)) {
                throw new IllegalArgumentException("禁止查询列 " + col);
            }
        }

        // ⑥ 通配符
        if (containsStar(ps)) {
            throw new IllegalArgumentException("禁止 SELECT *，必须显式列出列名");
        }

        // ⑦ 行数
        applyLimit(ps);

        return ps.toString();
    }


    private static Set<String> collectColumns(PlainSelect ps) {
        Set<String> cols = new HashSet<>();
        ExpressionVisitorAdapter collector = new ExpressionVisitorAdapter() {
            @Override
            public void visit(Column column) {
                String name = column.getColumnName().replaceAll("[`\"]", "").toLowerCase();
                cols.add(name);
            }
        };
        List<SelectItem<?>> items = ps.getSelectItems();
        if (items != null) {
            for (SelectItem<?> item : items) {
                if (item.getExpression() != null) item.getExpression().accept(collector);
            }
        }
        if (ps.getWhere()  != null) ps.getWhere().accept(collector);
        if (ps.getHaving() != null) ps.getHaving().accept(collector);

        if (ps.getOrderByElements() != null){
            for (OrderByElement orderByElement : ps.getOrderByElements()) {
                orderByElement.getExpression().accept(collector);
            }
        }

        if (ps.getGroupBy() != null) {
            GroupByElement gb = ps.getGroupBy();
            if (gb.getGroupByExpressions() != null) gb.getGroupByExpressions().accept(collector);
            for (ExpressionList<?> set : gb.getGroupingSets()) set.accept(collector);
        }
        return cols;
    }

    private static boolean containsStar(PlainSelect ps) {
        List<SelectItem<?>> items = ps.getSelectItems();
        if (items == null) return false;
        for (SelectItem<?> item : items) {
            // AllTableColumns 继承自 AllColumns，所以 `*` 和 `emp.*` 都会被这条抓住
            if (item.getExpression() instanceof AllColumns) return true;
        }
        return false;
    }

    private static void applyLimit(PlainSelect ps) {
        long n = MAX_ROWS;
        if (ps.getLimit() != null && ps.getLimit().getRowCount() instanceof LongValue lv) {
            n = Math.min(lv.getValue(), MAX_ROWS);   // 模型写的 500 会被收紧成 100
        }
        ps.setLimit(new Limit().withRowCount(new LongValue(n)));
    }

    private static String normalizeTable(String raw) {
        String t = raw.toLowerCase();
        int dot = t.lastIndexOf('.');
        if (dot < 0) return t;
        String db = t.substring(0, dot);
        if (!CURRENT_DB.equals(db)) {
            throw new IllegalArgumentException("不允许跨库访问 " + raw);
        }
        return t.substring(dot + 1);
    }

    public static void main(String[] args) {
        String[] dirty = {
                "UPDATE emp SET salary = 99999 WHERE name = '李逵'",
                "SELECT id, password FROM emp",
                "SELECT * FROM emp",
                "SELECT emp.* FROM emp",
                "SELECT 'please select from user' AS msg",
                "SELECT id FROM emp; DROP TABLE emp",
                "SELECT id FROM mysql.user",
                "SELECT id, name FROM emp",
                "SELECT id, name FROM emp LIMIT 500",
                "SELECT name FROM emp WHERE password IS NOT NULL",
                "SELECT COUNT(*) AS total FROM emp GROUP BY password",              // 应拦截
                "SELECT id FROM emp ORDER BY password",                              // 应拦截
                "SELECT job, COUNT(*) FROM emp GROUP BY job",                        // 应通过
                "SELECT dept_id, COUNT(*) FROM emp GROUP BY dept_id HAVING COUNT(*) > 3",  // 应通过
                "SELECT `password` FROM emp",                                        // 应拦截（反引号修复后）
                "SELECT job FROM emp GROUP BY GROUPING SETS ((job),(password))",    // 应拦截
                "SELECT id, name FROM emp",                                  // 通过
                "SELECT 'SELECT' AS msg",                                    // 通过 ← 验证剥离生效
                "SELECT id, name FROM ems.emp",                              // 通过 ← 验证归一化生效
                "SELECT id FROM mysql.user",                                 // 拦截（跨库）
                "SELECT id FROM emp WHERE dept_id IN (SELECT id FROM dept)", // 拦截（子查询）

        };
        for (String sql : dirty) {
            try {
                System.out.println("[通过] " + check(sql));
            } catch (Exception e) {
                System.out.println("[拦截] " + e.getMessage());
            }
        }
    }
}
