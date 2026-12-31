package de.ggvalueinc.thru;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** What the catalog of map packages says. */
final class Catalog {

    private Catalog() { }

    /**
     * Ids of all packages in the catalog, or null if it is not beyond doubt: packages are
     * deleted by this list, so an empty one or a single odd entry means that none is.
     */
    static Set<String> ids(String catalog) {
        try {
            JSONArray all = new JSONObject(catalog).getJSONArray("packages");
            Set<String> out = new HashSet<>();
            for (int i = 0; i < all.length(); i++) {
                String id = all.getJSONObject(i).getString("id");
                if (!PackIds.valid(id)) return null;
                out.add(id);
            }
            return out.isEmpty() ? null : out;
        } catch (JSONException | NullPointerException e) {
            return null;
        }
    }
}
