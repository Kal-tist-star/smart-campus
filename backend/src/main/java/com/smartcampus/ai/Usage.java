package com.smartcampus.ai;

import lombok.Data;

/**
 * 大模型调用用量统计(输入/输出 token),供用量统计与对比实验
 */
@Data
public class Usage {

    private int promptTokens;

    private int completionTokens;

    public Usage() {
    }

    public Usage(int promptTokens, int completionTokens) {
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
    }

    public int totalTokens() {
        return promptTokens + completionTokens;
    }
}
