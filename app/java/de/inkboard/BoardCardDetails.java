package de.inkboard;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;

final class BoardCardDetails {
    enum Status { NONE, TODO, IN_PROGRESS, DONE }

    static final BoardCardDetails EMPTY = new BoardCardDetails(Status.NONE, "", "", "", "");

    final Status status;
    final String tags, link, startDate, dueDate;

    BoardCardDetails(Status status, String tags, String link, String startDate, String dueDate) {
        this.status = status;
        this.tags = tags;
        this.link = link;
        this.startDate = startDate;
        this.dueDate = dueDate;
    }

    static BoardCardDetails fromJson(JSONObject source) {
        if (source == null) return EMPTY;
        Status status;
        try {
            status = Status.valueOf(source.optString("status", Status.NONE.name()));
        } catch (IllegalArgumentException unknown) {
            status = Status.NONE;
        }
        return new BoardCardDetails(status, source.optString("tags"), source.optString("link"),
                source.optString("startDate"), source.optString("dueDate"));
    }

    JSONObject toJson() throws JSONException {
        JSONObject data = new JSONObject();
        if (status != Status.NONE) data.put("status", status.name());
        if (!tags.isEmpty()) data.put("tags", tags);
        if (!link.isEmpty()) data.put("link", link);
        if (!startDate.isEmpty()) data.put("startDate", startDate);
        if (!dueDate.isEmpty()) data.put("dueDate", dueDate);
        return data;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof BoardCardDetails)) return false;
        BoardCardDetails details = (BoardCardDetails) other;
        return status == details.status && tags.equals(details.tags) && link.equals(details.link)
                && startDate.equals(details.startDate) && dueDate.equals(details.dueDate);
    }

    @Override public int hashCode() {
        return Objects.hash(status, tags, link, startDate, dueDate);
    }
}
