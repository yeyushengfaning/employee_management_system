package com.yeyu.service.impl;

import com.yeyu.agent.AgentSchema;
import com.yeyu.agent.SqlGuard;
import com.yeyu.pojo.AgentAnswer;
import com.yeyu.service.AgentService;
import dev.langchain4j.model.chat.ChatModel;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AgentServiceImpl implements AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentServiceImpl.class);

    @Resource
    private ChatModel chatModel;

    @Resource
    private DataSource dataSource;

    public AgentAnswer ask(String question) {
        String prompt = AgentSchema.SYSTEM.formatted(AgentSchema.SCHEMA)
                + "\n【用户问题】" + question;

        String raw = chatModel.chat(prompt);
        log.debug("【模型原始输出】{}", raw);

        try {
            return attempt(raw, null);
        } catch (Exception first) {
            log.warn("【首次失败】{}", first.getMessage());

            String retryRaw = chatModel.chat(
                    AgentSchema.FIX_PROMPT.formatted(first.getMessage(), raw));
            log.debug("【重试输出】{}", retryRaw);

            return attempt(retryRaw, "已自动修正：" + first.getMessage());
        }
    }

    /** 清洗 → 校验 → 执行。任何一步失败都向上抛，由 ask() 决定是否重试 */
    private AgentAnswer attempt(String raw, String note) {
        String sql = SqlGuard.check(clean(raw));
        log.info("【通过校验】{}", sql);
        return execute(sql, note);
    }

    /** 把模型可能带出来的 ```、解释文字、尾分号清掉 */
    static String clean(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("模型未返回内容");
        }
        String s = raw.strip();
        s = s.replaceAll("(?s)```[a-zA-Z]*\\s*(.*?)```", "$1");   // 剥代码块
        int i = s.toUpperCase().indexOf("SELECT");
        if (i > 0) s = s.substring(i);                            // 砍掉前面的解释
        s = s.replaceAll(";\\s*$", "").strip();                   // 去尾分号
        if (s.isEmpty()) {
            throw new IllegalArgumentException("模型未返回 SQL");
        }
        return s;
    }

    private AgentAnswer execute(String sql, String note) {
        try (Connection conn = dataSource.getConnection();
             Statement st = conn.createStatement()) {

            st.setMaxRows(100);        // 和 guard 的 LIMIT 双保险
            st.setQueryTimeout(5);     // 防全表扫描卡死，demo 必备

            try (ResultSet rs = st.executeQuery(sql)) {
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();

                List<String> cols = new ArrayList<>(n);
                for (int i = 1; i <= n; i++) cols.add(md.getColumnLabel(i));

                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= n; i++) row.put(md.getColumnLabel(i), normalize(rs.getObject(i)));
                    rows.add(row);
                }

                return AgentAnswer.builder()
                        .sql(sql)
                        .columns(cols)
                        .rows(rows)
                        .rowCount(rows.size())
                        .note(note)
                        .build();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("SQL 执行失败：" + e.getMessage(), e);
        }
    }

    /** 让日期时间以可读字符串返回，否则前端会看到时间戳或 [2026,11,18,...] */
    private static Object normalize(Object v) {
        if (v instanceof Timestamp ts) return ts.toLocalDateTime().toString().replace('T', ' ');
        if (v instanceof Date d) return d.toLocalDate().toString();
        if (v instanceof Time t) return t.toLocalTime().toString();
        if (v instanceof byte[] b) return "(binary " + b.length + " bytes)";
        return v;
    }
}
