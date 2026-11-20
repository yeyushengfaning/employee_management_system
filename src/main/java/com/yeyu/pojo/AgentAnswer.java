package com.yeyu.pojo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class AgentAnswer {
    private String sql;              // 最终执行的 SQL（前端可展示，方便演示）
    private List<String> columns;
    private List<List<Object>> rows;
    private Integer rowCount;
    private String note;             // "重试后成功" / "原 SQL 被拒原因"
}

