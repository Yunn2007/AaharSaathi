package org.aaharsaathi.android;

final class PreviewCatalog {
    record Step(String title, String instruction, int timerSeconds) {}

    record Recipe(String title, String[] ingredients, Step[] steps, boolean verified,
                  String missingIngredient, String sampleSwap) {}

    static final Recipe KHICHDI = new Recipe(
        "Moong dal khichdi",
        new String[]{"½ cup rice", "½ cup split yellow moong dal", "½ tsp cumin seeds",
            "1 tsp neutral oil", "3 cups water", "Salt to taste"},
        new Step[]{
            new Step("Rinse the rice and dal", "Rinse the rice and dal together until the water is mostly clear. Drain well.", 0),
            new Step("Toast the cumin", "Warm the oil in a pot over medium heat. Add the cumin and stir for 30 seconds.", 30),
            new Step("Simmer until soft", "Add rice, dal, water, and salt. Bring to a boil, then cover and simmer until both the rice and dal are soft.", 25 * 60)
        },
        true, null, "Use one teaspoon of oil to toast the cumin."
    );

    static final Recipe LEMON_KHICHDI = new Recipe(
        "Lemon khichdi",
        new String[]{"½ cup rice", "½ cup split yellow moong dal", "½ tsp cumin seeds",
            "1 tsp neutral oil", "3 cups water", "1 lemon", "Salt to taste"},
        new Step[]{
            KHICHDI.steps()[0],
            KHICHDI.steps()[1],
            new Step("Simmer and finish with lemon", "Add rice, dal, water, and salt. Cover and simmer until soft, then turn off the heat and stir in lemon juice to taste.", 25 * 60)
        },
        true, "Lemon", null
    );

    static final Recipe POHA = new Recipe(
        "Tomato poha",
        new String[]{"1 cup thick poha", "1 tomato", "½ tsp cumin seeds",
            "1 tsp neutral oil", "¼ tsp turmeric", "Salt to taste"},
        new Step[]{
            new Step("Rinse the poha", "Rinse the poha briefly in a strainer. Leave it to drain and soften.", 0),
            new Step("Cook the tomato and spices", "Warm the oil, stir in the cumin, then add the chopped tomato and turmeric. Cook until the tomato softens.", 3 * 60),
            new Step("Fold in the poha", "Add the softened poha and salt. Fold gently and heat until steaming.", 2 * 60)
        },
        false, null, null
    );

    private PreviewCatalog() {}

    static Recipe recipe(boolean ingredientMode, int index) {
        if (index == 0) {
            return KHICHDI;
        }
        return ingredientMode ? LEMON_KHICHDI : POHA;
    }
}
