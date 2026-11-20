package com.sequenceiq.maintenance.api.v1.task.model.response;

import java.util.ArrayList;
import java.util.List;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

public abstract class MaintenanceWindowPagedResponse<T> {

    @Schema(description = ModelDescriptions.PagedResponse.ITEMS)
    private List<T> items = new ArrayList<>();

    @Schema(description = ModelDescriptions.PagedResponse.PAGE)
    private int page;

    @Schema(description = ModelDescriptions.PagedResponse.SIZE)
    private int size;

    @Schema(description = ModelDescriptions.PagedResponse.TOTAL_ELEMENTS)
    private long totalElements;

    @Schema(description = ModelDescriptions.PagedResponse.TOTAL_PAGES)
    private int totalPages;

    public List<T> getItems() {
        return items;
    }

    public void setItems(List<T> items) {
        this.items = items;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int getSize() {
        return size;
    }

    public void setSize(int size) {
        this.size = size;
    }

    public long getTotalElements() {
        return totalElements;
    }

    public void setTotalElements(long totalElements) {
        this.totalElements = totalElements;
    }

    public int getTotalPages() {
        return totalPages;
    }

    public void setTotalPages(int totalPages) {
        this.totalPages = totalPages;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{" +
                "items=" + items +
                ", page=" + page +
                ", size=" + size +
                ", totalElements=" + totalElements +
                ", totalPages=" + totalPages +
                '}';
    }
}
