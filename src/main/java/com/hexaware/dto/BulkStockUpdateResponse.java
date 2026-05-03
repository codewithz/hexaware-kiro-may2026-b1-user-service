package com.hexaware.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class BulkStockUpdateResponse {
    
    private int totalProcessed;
    private int successfulUpdates;
    private int failedUpdates;
    private List<String> errors;
}