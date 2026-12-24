package com.smartcampus.dto;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class ScoreRequest {

    private Long selectionId;

    private BigDecimal score;

    private String scoreType;
}
