"""Curated gold-standard seed script for AaharSaathi (Teammate 1).

Usage:
    # Validate locally without touching Supabase:
    backend/.venv/bin/python -m app.db.seed --dry-run

    # Idempotently upsert ingredients + 25 verified recipes into Supabase:
    backend/.venv/bin/python -m app.db.seed
"""

from __future__ import annotations

import argparse
from pathlib import Path
from typing import Any

from dotenv import load_dotenv

from app.db.client import (
    compute_recipe_safety_metadata,
    get_supabase_client,
    make_token_sorted_slug,
)

# Load backend/.env when run as a local script
load_dotenv(dotenv_path=Path(__file__).resolve().parents[2] / ".env", override=False)


def _ing(
    canonical_name: str,
    aliases: list[str] | None = None,
    *,
    pantry: bool = False,
    veg: bool = True,
    vegan: bool = True,
    jain: bool = True,
    egg: bool = True,
    allergens: list[str] | None = None,
) -> dict[str, Any]:
    return {
        "canonical_name": canonical_name,
        "aliases": aliases or [],
        "is_pantry_basic": pantry,
        "is_veg": veg,
        "is_vegan": vegan,
        "is_jain": jain,
        "is_eggetarian": egg,
        "allergens": allergens or [],
    }


NORMALIZED_INGREDIENTS: list[dict[str, Any]] = [
    # Pantry staples (excluded from missing-ingredient count in Mode B)
    _ing("salt", ["namak", "uppu", "meeth"], pantry=True),
    _ing("water", ["paani", "pani", "neeru", "tanni"], pantry=True),
    _ing("vegetable oil", ["oil", "cooking oil", "tel", "ennai"], pantry=True),
    _ing("turmeric powder", ["haldi", "manjal", "pasupu"], pantry=True),
    _ing("red chili powder", ["lal mirch", "chili powder", "mirch powder", "karam"], pantry=True),
    _ing("coriander powder", ["dhaniya powder", "dhania powder", "malli podi"], pantry=True),
    _ing("cumin seeds", ["jeera", "jira", "jeeragam"], pantry=True),
    _ing("cumin powder", ["jeera powder", "bhuna jeera"], pantry=True),
    _ing("mustard seeds", ["rai", "sarson", "kadugu", "aavalu"], pantry=True),
    _ing("black pepper", ["kali mirch", "milagu"], pantry=True),
    _ing("garam masala", ["indian spice blend"], pantry=True),
    _ing("asafoetida", ["hing", "perungayam"], pantry=True),
    _ing("sugar", ["cheeni", "chini", "sakkarai"], pantry=True),
    _ing("bay leaf", ["tej patta"], pantry=True),
    _ing("cardamom", ["elaichi", "green cardamom", "yelakkai"], pantry=True),
    _ing("cinnamon", ["dalchini", "pattai"], pantry=True),
    _ing("cloves", ["laung", "lavangam"], pantry=True),
    _ing("kasuri methi", ["dried fenugreek leaves"], pantry=True),
    _ing("tamarind", ["imli", "puli"], pantry=True),
    _ing("chana masala powder", ["chole masala"], pantry=True),
    _ing("tea leaves", ["chai patti", "black tea"], pantry=True),
    _ing("jaggery", ["gur", "gud", "vellam"], pantry=True),
    # Fresh vegetables & aromatics
    _ing("onion", ["pyaaz", "pyaz", "kanda", "vengayam", "ullipay"], jain=False),
    _ing("garlic", ["lahsun", "lehsun", "poondu", "vellulli"], jain=False),
    _ing("ginger", ["adrak", "inji", "allam"], jain=False),
    _ing("potato", ["aloo", "alu", "batata", "urulaikizhangu"], jain=False),
    _ing("tomato", ["tamatar", "thakkali", "tameta"]),
    _ing("green chili", ["hari mirch", "pacha milagai", "hirvi mirchi"]),
    _ing("coriander leaves", ["dhaniya", "cilantro", "kothimbir", "kothamalli"]),
    _ing("curry leaves", ["kadi patta", "kariveppilai"]),
    _ing("lemon", ["nimbu", "lime", "elumichai"]),
    _ing("spinach", ["palak", "keerai", "palakura"]),
    _ing("cauliflower", ["gobi", "gobhi", "phool gobi"]),
    _ing("green peas", ["matar", "mutter", "pattani"]),
    _ing("bell pepper", ["capsicum", "shimla mirch", "simla mirch"]),
    _ing("okra", ["bhindi", "bhendi", "vendakkai", "lady finger"]),
    _ing("carrot", ["gajar", "gajjar"], jain=False),
    _ing("cucumber", ["kheera", "kakdi", "vellari"]),
    # Dairy
    _ing("paneer", ["panir", "cottage cheese", "chhena"], vegan=False, allergens=["dairy"]),
    _ing("ghee", ["clarified butter", "tuppa", "neyyi"], vegan=False, allergens=["dairy"]),
    _ing("butter", ["makhan", "makkhan"], vegan=False, allergens=["dairy"]),
    _ing("yogurt", ["curd", "dahi", "thayir", "perugu"], vegan=False, allergens=["dairy"]),
    _ing("milk", ["doodh", "paal", "paalu"], vegan=False, allergens=["dairy"]),
    _ing("fresh cream", ["malai", "cream"], vegan=False, allergens=["dairy"]),
    # Grains, legumes, flours & nuts
    _ing("basmati rice", ["rice", "chawal", "arisi", "bhat"]),
    _ing("poha", ["flattened rice", "aval", "chivda", "atukulu"]),
    _ing("semolina", ["sooji", "suji", "rava"], allergens=["gluten"]),
    _ing("whole wheat flour", ["atta", "gehu atta", "wheat flour"], allergens=["gluten"]),
    _ing("besan", ["gram flour", "chickpea flour", "kadala maavu"]),
    _ing("toor dal", ["arhar dal", "pigeon pea lentils", "thuvaram paruppu"]),
    _ing("moong dal", ["yellow moong dal", "moong", "payatham paruppu"]),
    _ing("chickpeas", ["chana", "chole", "kabuli chana", "kondakadalai"]),
    _ing("kidney beans", ["rajma", "red kidney beans"]),
    _ing("peanuts", ["moongphali", "shengdana", "groundnut", "verkadalai"], allergens=["peanuts"]),
    _ing("cashews", ["kaju", "cashew nuts", "mundiri"], allergens=["tree_nuts"]),
    _ing("soy chunks", ["soya chunks", "meal maker", "nutrela"], allergens=["soy"]),
    # Egg & Non-veg
    _ing("egg", ["anda", "muttai", "eggs"], veg=False, vegan=False, jain=False, egg=True, allergens=["eggs"]),
    _ing("chicken", ["murgh", "chicken breast", "chicken thigh"], veg=False, vegan=False, jain=False, egg=False),
]


def _step(step_num: int, instruction: str, timer_sec: int = 0) -> dict[str, Any]:
    return {"step": step_num, "instruction": instruction, "timer_sec": timer_sec}


def _qty(name: str, quantity: str) -> dict[str, str]:
    return {"name": name, "quantity": quantity}


CURATED_RECIPES: list[dict[str, Any]] = [
    {
        "title": "Paneer Butter Masala",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 25,
        "servings": 3,
        "est_cost_inr": 140,
        "swiggy_avg_cost_inr": 340,
        "ingredients": [
            _qty("paneer", "250 g cubed"),
            _qty("butter", "2 tbsp"),
            _qty("onion", "2 medium chopped"),
            _qty("tomato", "3 medium chopped"),
            _qty("cashews", "12 whole"),
            _qty("ginger", "1 inch piece"),
            _qty("garlic", "4 cloves"),
            _qty("fresh cream", "3 tbsp"),
            _qty("red chili powder", "1 tsp"),
            _qty("garam masala", "1/2 tsp"),
            _qty("kasuri methi", "1 tsp"),
            _qty("salt", "to taste"),
            _qty("water", "1/2 cup"),
        ],
        "steps": [
            _step(1, "Melt 1 tbsp butter in a pan and saute onions, ginger, garlic, and cashews until soft.", 300),
            _step(2, "Add chopped tomatoes and salt, cover, and cook until completely mushy.", 480),
            _step(3, "Cool slightly and blend the mixture into a smooth puree.", 120),
            _step(4, "Add remaining butter, strain the puree into the pan, and stir in red chili powder.", 180),
            _step(5, "Pour in water and simmer until the gravy thickens and glows.", 300),
            _step(6, "Fold in paneer cubes, crushed kasuri methi, garam masala, and fresh cream; simmer gently.", 180),
        ],
    },
    {
        "title": "Dal Tadka",
        "cuisine": "North Indian",
        "prep_time_min": 10,
        "cook_time_min": 25,
        "servings": 3,
        "est_cost_inr": 55,
        "swiggy_avg_cost_inr": 210,
        "ingredients": [
            _qty("toor dal", "1 cup rinsed"),
            _qty("water", "3 cups"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("vegetable oil", "2 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("asafoetida", "1 pinch"),
            _qty("onion", "1 medium finely chopped"),
            _qty("tomato", "1 medium chopped"),
            _qty("garlic", "5 cloves minced"),
            _qty("green chili", "2 slit"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Pressure cook rinsed toor dal with water, turmeric, and salt for 3 whistles.", 720),
            _step(2, "Let pressure release naturally and whisk the cooked dal until smooth.", 180),
            _step(3, "Heat oil in a small pan; crackle cumin seeds and add asafoetida and garlic.", 60),
            _step(4, "Add onions and green chilies; saute until golden brown.", 240),
            _step(5, "Stir in tomatoes and red chili powder; cook until oil separates.", 240),
            _step(6, "Pour tadka over hot dal, simmer briefly, and garnish with coriander leaves.", 120),
        ],
    },
    {
        "title": "Jeera Rice",
        "cuisine": "North Indian",
        "prep_time_min": 10,
        "cook_time_min": 15,
        "servings": 3,
        "est_cost_inr": 40,
        "swiggy_avg_cost_inr": 170,
        "ingredients": [
            _qty("basmati rice", "1 cup soaked 15 min"),
            _qty("water", "2 cups"),
            _qty("vegetable oil", "1 tbsp"),
            _qty("cumin seeds", "1.5 tsp"),
            _qty("bay leaf", "1 leaf"),
            _qty("cardamom", "2 pods"),
            _qty("cloves", "2 whole"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "1 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil in a pot and sizzle cumin seeds, bay leaf, cardamom, and cloves.", 60),
            _step(2, "Add drained basmati rice and gently stir for a minute to coat.", 60),
            _step(3, "Pour in water and salt, bring to a boil, then cover on low heat.", 600),
            _step(4, "Turn off heat, rest covered, then fluff with a fork and top with coriander.", 300),
        ],
    },
    {
        "title": "Chana Masala",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 30,
        "servings": 4,
        "est_cost_inr": 75,
        "swiggy_avg_cost_inr": 250,
        "ingredients": [
            _qty("chickpeas", "1.5 cups boiled"),
            _qty("vegetable oil", "2 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("bay leaf", "1 leaf"),
            _qty("onion", "2 medium finely chopped"),
            _qty("tomato", "2 medium pureed"),
            _qty("ginger", "1 inch grated"),
            _qty("garlic", "4 cloves minced"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("coriander powder", "1.5 tsp"),
            _qty("chana masala powder", "2 tsp"),
            _qty("red chili powder", "1 tsp"),
            _qty("salt", "to taste"),
            _qty("water", "1 cup"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil and bloom cumin seeds and bay leaf until fragrant.", 60),
            _step(2, "Saute onions until deep golden, then add ginger and garlic.", 360),
            _step(3, "Stir in turmeric, coriander powder, red chili powder, and chana masala powder.", 60),
            _step(4, "Add tomato puree and salt; cook until oil glistens on the edges.", 360),
            _step(5, "Add boiled chickpeas and water; lightly mash a few chickpeas for body.", 60),
            _step(6, "Simmer uncovered until rich and thick, then garnish with coriander.", 600),
        ],
    },
    {
        "title": "Aloo Gobi",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 20,
        "servings": 3,
        "est_cost_inr": 50,
        "swiggy_avg_cost_inr": 210,
        "ingredients": [
            _qty("potato", "2 medium cubed"),
            _qty("cauliflower", "1 small head florets"),
            _qty("vegetable oil", "2 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("onion", "1 medium sliced"),
            _qty("ginger", "1 tsp grated"),
            _qty("tomato", "1 medium chopped"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("coriander powder", "1 tsp"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("garam masala", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil in a wide kadai and crackle cumin seeds.", 45),
            _step(2, "Saute onions and ginger until translucent.", 180),
            _step(3, "Toss in potatoes, cauliflower, turmeric, and salt; stir well.", 180),
            _step(4, "Cover and cook on low-medium heat, stirring occasionally until tender.", 600),
            _step(5, "Add tomatoes, coriander powder, and red chili powder; roast uncovered until dry.", 240),
            _step(6, "Finish with garam masala and fresh coriander leaves.", 60),
        ],
    },
    {
        "title": "Palak Paneer",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 20,
        "servings": 3,
        "est_cost_inr": 120,
        "swiggy_avg_cost_inr": 310,
        "ingredients": [
            _qty("spinach", "250 g washed"),
            _qty("paneer", "200 g cubed"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("onion", "1 medium finely chopped"),
            _qty("garlic", "4 cloves minced"),
            _qty("ginger", "1/2 inch grated"),
            _qty("green chili", "1 chopped"),
            _qty("tomato", "1 small chopped"),
            _qty("garam masala", "1/2 tsp"),
            _qty("fresh cream", "2 tbsp"),
            _qty("salt", "to taste"),
            _qty("water", "1/2 cup"),
        ],
        "steps": [
            _step(1, "Blanch spinach in boiling water, drain, and cool in cold water.", 180),
            _step(2, "Blend blanched spinach and green chili into a vibrant puree.", 90),
            _step(3, "Heat oil, crackle cumin seeds, and saute garlic, ginger, and onions.", 240),
            _step(4, "Add tomato and salt; cook until softened.", 180),
            _step(5, "Pour in spinach puree and water; simmer gently without covering.", 300),
            _step(6, "Fold in paneer cubes, garam masala, and cream; heat through gently.", 180),
        ],
    },
    {
        "title": "Kanda Poha",
        "cuisine": "Maharashtrian",
        "prep_time_min": 10,
        "cook_time_min": 12,
        "servings": 2,
        "est_cost_inr": 35,
        "swiggy_avg_cost_inr": 150,
        "ingredients": [
            _qty("poha", "1.5 cups rinsed & drained"),
            _qty("onion", "1 medium chopped"),
            _qty("peanuts", "3 tbsp raw"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("mustard seeds", "1 tsp"),
            _qty("curry leaves", "8 leaves"),
            _qty("green chili", "2 chopped"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("sugar", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("lemon", "1/2 juiced"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Rinse poha gently in a colander and let drain so grains stay fluffy.", 300),
            _step(2, "Heat oil in a kadai and fry peanuts until crunchy; set aside.", 150),
            _step(3, "Add mustard seeds, curry leaves, and green chilies to the oil.", 45),
            _step(4, "Saute onions until soft, then stir in turmeric powder.", 180),
            _step(5, "Add drained poha, salt, and sugar; toss gently and steam covered.", 180),
            _step(6, "Top with roasted peanuts, fresh lemon juice, and coriander.", 30),
        ],
    },
    {
        "title": "Masala Chai",
        "cuisine": "Pan-Indian",
        "prep_time_min": 5,
        "cook_time_min": 10,
        "servings": 2,
        "est_cost_inr": 20,
        "swiggy_avg_cost_inr": 95,
        "ingredients": [
            _qty("water", "1 cup"),
            _qty("milk", "1 cup"),
            _qty("tea leaves", "2 tsp"),
            _qty("cardamom", "2 pods crushed"),
            _qty("cloves", "1 clove"),
            _qty("cinnamon", "1 small piece"),
            _qty("sugar", "2 tsp"),
        ],
        "steps": [
            _step(1, "Bring water to a rolling boil with crushed cardamom, clove, and cinnamon.", 180),
            _step(2, "Add tea leaves and sugar; simmer until dark and aromatic.", 120),
            _step(3, "Pour in milk and bring to a gentle boil, lowering flame twice.", 240),
            _step(4, "Strain into cups and serve hot.", 30),
        ],
    },
    {
        "title": "Jain Besan Chilla",
        "cuisine": "North Indian",
        "prep_time_min": 10,
        "cook_time_min": 12,
        "servings": 2,
        "est_cost_inr": 35,
        "swiggy_avg_cost_inr": 160,
        "ingredients": [
            _qty("besan", "1 cup"),
            _qty("water", "3/4 cup"),
            _qty("tomato", "1 small finely chopped"),
            _qty("bell pepper", "1/4 cup finely chopped"),
            _qty("green chili", "1 minced"),
            _qty("coriander leaves", "2 tbsp chopped"),
            _qty("turmeric powder", "1/4 tsp"),
            _qty("cumin seeds", "1/2 tsp"),
            _qty("asafoetida", "1 pinch"),
            _qty("salt", "to taste"),
            _qty("vegetable oil", "1 tbsp"),
        ],
        "steps": [
            _step(1, "Whisk besan, water, turmeric, cumin, asafoetida, and salt into a smooth batter.", 120),
            _step(2, "Fold in tomato, bell pepper, green chili, and coriander; rest batter.", 300),
            _step(3, "Grease a hot tawa and spread a ladle of batter thinly into a circle.", 60),
            _step(4, "Cook until edges lift and base turns golden brown.", 150),
            _step(5, "Flip and cook the other side until crisp spots appear.", 120),
        ],
    },
    {
        "title": "Rava Upma",
        "cuisine": "South Indian",
        "prep_time_min": 10,
        "cook_time_min": 15,
        "servings": 2,
        "est_cost_inr": 30,
        "swiggy_avg_cost_inr": 140,
        "ingredients": [
            _qty("semolina", "1 cup"),
            _qty("water", "2.5 cups"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("mustard seeds", "1 tsp"),
            _qty("curry leaves", "8 leaves"),
            _qty("green chili", "2 slit"),
            _qty("tomato", "1 small chopped"),
            _qty("green peas", "1/4 cup"),
            _qty("asafoetida", "1 pinch"),
            _qty("salt", "to taste"),
            _qty("lemon", "1/2 juiced"),
            _qty("coriander leaves", "1 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Dry roast semolina on low flame until aromatic without browning; set aside.", 240),
            _step(2, "Heat oil, pop mustard seeds, and add curry leaves, green chilies, and asafoetida.", 45),
            _step(3, "Saute tomato and green peas for a couple of minutes.", 150),
            _step(4, "Pour in water and salt, then bring to a full boil.", 180),
            _step(5, "Slowly rain in roasted semolina while stirring to prevent lumps; cover on low.", 240),
            _step(6, "Finish with lemon juice and coriander leaves.", 30),
        ],
    },
    {
        "title": "Rajma Masala",
        "cuisine": "Punjabi",
        "prep_time_min": 15,
        "cook_time_min": 35,
        "servings": 4,
        "est_cost_inr": 80,
        "swiggy_avg_cost_inr": 240,
        "ingredients": [
            _qty("kidney beans", "1.5 cups soaked & boiled"),
            _qty("vegetable oil", "2 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("bay leaf", "1 leaf"),
            _qty("onion", "2 medium finely chopped"),
            _qty("tomato", "3 medium pureed"),
            _qty("ginger", "1 inch grated"),
            _qty("garlic", "5 cloves minced"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("coriander powder", "1.5 tsp"),
            _qty("red chili powder", "1 tsp"),
            _qty("garam masala", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("water", "1.5 cups"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil and sizzle cumin seeds and bay leaf.", 45),
            _step(2, "Saute onions until golden brown, then add ginger and garlic.", 360),
            _step(3, "Add tomato puree, turmeric, coriander powder, red chili powder, and salt.", 420),
            _step(4, "Stir in boiled rajma and water; mash a spoonful of beans to thicken gravy.", 120),
            _step(5, "Simmer on low until creamy and fragrant.", 900),
            _step(6, "Finish with garam masala and coriander leaves.", 60),
        ],
    },
    {
        "title": "Bhindi Masala",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 18,
        "servings": 3,
        "est_cost_inr": 55,
        "swiggy_avg_cost_inr": 210,
        "ingredients": [
            _qty("okra", "300 g washed, dried & sliced"),
            _qty("vegetable oil", "2 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("onion", "1 large sliced"),
            _qty("tomato", "1 medium chopped"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("coriander powder", "1 tsp"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("cumin powder", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("lemon", "1/2 juiced"),
        ],
        "steps": [
            _step(1, "Saute sliced okra in 1 tbsp oil until crisp-tender and non-sticky; set aside.", 420),
            _step(2, "Add remaining oil and crackle cumin seeds.", 45),
            _step(3, "Cook sliced onions until lightly browned.", 240),
            _step(4, "Add tomatoes and dry spices; cook until soft.", 180),
            _step(5, "Return okra to pan, add salt, and toss gently on low heat.", 180),
            _step(6, "Turn off flame and squeeze fresh lemon juice over top.", 30),
        ],
    },
    {
        "title": "Kadai Paneer",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 20,
        "servings": 3,
        "est_cost_inr": 130,
        "swiggy_avg_cost_inr": 320,
        "ingredients": [
            _qty("paneer", "250 g cubed"),
            _qty("bell pepper", "1 large cubed"),
            _qty("onion", "1 large cubed"),
            _qty("tomato", "3 medium chopped"),
            _qty("ginger", "1 inch julienned"),
            _qty("garlic", "4 cloves minced"),
            _qty("vegetable oil", "2 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("coriander powder", "1.5 tsp"),
            _qty("red chili powder", "1 tsp"),
            _qty("garam masala", "1/2 tsp"),
            _qty("kasuri methi", "1 tsp"),
            _qty("salt", "to taste"),
        ],
        "steps": [
            _step(1, "Saute cubed bell pepper and onion in hot oil for crunch; set aside.", 180),
            _step(2, "Crackle cumin seeds, then saute garlic and half the ginger.", 90),
            _step(3, "Add tomatoes and dry spices; cook down into a thick masala.", 420),
            _step(4, "Toss in paneer cubes, reserved peppers, onions, and salt.", 180),
            _step(5, "Sprinkle crushed kasuri methi, garam masala, and remaining ginger; serve hot.", 120),
        ],
    },
    {
        "title": "Egg Bhurji",
        "cuisine": "Pan-Indian",
        "prep_time_min": 8,
        "cook_time_min": 10,
        "servings": 2,
        "est_cost_inr": 45,
        "swiggy_avg_cost_inr": 180,
        "ingredients": [
            _qty("egg", "4 large"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("cumin seeds", "1/2 tsp"),
            _qty("onion", "1 medium finely chopped"),
            _qty("tomato", "1 medium finely chopped"),
            _qty("green chili", "2 chopped"),
            _qty("turmeric powder", "1/4 tsp"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("garam masala", "1/4 tsp"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil, crackle cumin seeds, and saute onions and green chilies.", 180),
            _step(2, "Add tomato, turmeric, red chili powder, and salt; cook until soft.", 150),
            _step(3, "Crack eggs directly into the pan and scramble softly on low-medium heat.", 180),
            _step(4, "Finish with garam masala and fresh coriander while eggs remain moist.", 45),
        ],
    },
    {
        "title": "Masala Omelette",
        "cuisine": "Pan-Indian",
        "prep_time_min": 5,
        "cook_time_min": 6,
        "servings": 1,
        "est_cost_inr": 25,
        "swiggy_avg_cost_inr": 130,
        "ingredients": [
            _qty("egg", "2 large"),
            _qty("onion", "2 tbsp finely chopped"),
            _qty("tomato", "2 tbsp finely chopped"),
            _qty("green chili", "1 minced"),
            _qty("coriander leaves", "1 tbsp chopped"),
            _qty("turmeric powder", "1/4 tsp"),
            _qty("black pepper", "1/4 tsp"),
            _qty("salt", "to taste"),
            _qty("vegetable oil", "1 tsp"),
        ],
        "steps": [
            _step(1, "Beat eggs briskly with onion, tomato, green chili, coriander, and spices.", 60),
            _step(2, "Heat oil in a non-stick skillet and pour in the egg mixture.", 30),
            _step(3, "Cook undisturbed until the bottom sets and edges firm up.", 150),
            _step(4, "Flip carefully and cook the second side until golden.", 90),
        ],
    },
    {
        "title": "Butter Chicken",
        "cuisine": "North Indian",
        "prep_time_min": 20,
        "cook_time_min": 30,
        "servings": 4,
        "est_cost_inr": 210,
        "swiggy_avg_cost_inr": 420,
        "ingredients": [
            _qty("chicken", "500 g boneless bite-size"),
            _qty("yogurt", "3 tbsp"),
            _qty("butter", "2 tbsp"),
            _qty("onion", "1 large chopped"),
            _qty("tomato", "4 medium chopped"),
            _qty("cashews", "10 whole"),
            _qty("ginger", "1 inch piece"),
            _qty("garlic", "5 cloves"),
            _qty("fresh cream", "3 tbsp"),
            _qty("red chili powder", "1.5 tsp"),
            _qty("garam masala", "1 tsp"),
            _qty("kasuri methi", "1 tsp"),
            _qty("salt", "to taste"),
            _qty("water", "1/2 cup"),
        ],
        "steps": [
            _step(1, "Marinate chicken with yogurt, half the chili powder, and salt.", 600),
            _step(2, "Sear chicken in 1 tbsp butter until lightly charred and mostly cooked; set aside.", 420),
            _step(3, "In the same pan, soften onion, tomatoes, cashews, ginger, and garlic with water.", 600),
            _step(4, "Blend smoothly and strain back into the pan with remaining butter.", 120),
            _step(5, "Stir in remaining chili powder and simmer until velvety.", 300),
            _step(6, "Add chicken, garam masala, kasuri methi, and cream; simmer until tender.", 300),
        ],
    },
    {
        "title": "Home-Style Chicken Curry",
        "cuisine": "Pan-Indian",
        "prep_time_min": 15,
        "cook_time_min": 35,
        "servings": 4,
        "est_cost_inr": 175,
        "swiggy_avg_cost_inr": 350,
        "ingredients": [
            _qty("chicken", "500 g bone-in pieces"),
            _qty("vegetable oil", "2.5 tbsp"),
            _qty("onion", "2 large thinly sliced"),
            _qty("tomato", "2 medium chopped"),
            _qty("ginger", "1 inch grated"),
            _qty("garlic", "6 cloves minced"),
            _qty("bay leaf", "1 leaf"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("coriander powder", "2 tsp"),
            _qty("red chili powder", "1 tsp"),
            _qty("garam masala", "1 tsp"),
            _qty("salt", "to taste"),
            _qty("water", "1.5 cups"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil and add bay leaf; fry sliced onions until deeply browned.", 480),
            _step(2, "Add ginger and garlic; saute until raw smell disappears.", 120),
            _step(3, "Stir in tomatoes, turmeric, coriander powder, red chili powder, and salt.", 360),
            _step(4, "Add chicken pieces and sear on medium-high to coat evenly in masala.", 360),
            _step(5, "Pour in hot water, cover, and simmer until chicken is cooked through.", 900),
            _step(6, "Finish with garam masala and fresh coriander leaves.", 60),
        ],
    },
    {
        "title": "Moong Dal Khichdi",
        "cuisine": "Pan-Indian",
        "prep_time_min": 10,
        "cook_time_min": 20,
        "servings": 3,
        "est_cost_inr": 45,
        "swiggy_avg_cost_inr": 190,
        "ingredients": [
            _qty("basmati rice", "1/2 cup rinsed"),
            _qty("moong dal", "1/2 cup rinsed"),
            _qty("ghee", "1.5 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("asafoetida", "1 pinch"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("water", "3.5 cups"),
            _qty("salt", "to taste"),
        ],
        "steps": [
            _step(1, "Heat ghee in a pressure cooker; crackle cumin seeds and add asafoetida.", 45),
            _step(2, "Add rinsed rice, moong dal, and turmeric; stir for a minute.", 90),
            _step(3, "Pour in water and salt, close lid, and cook for 3-4 whistles.", 720),
            _step(4, "Allow pressure to drop naturally and mash gently for a comforting texture.", 240),
        ],
    },
    {
        "title": "Vegetable Pulao",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 18,
        "servings": 3,
        "est_cost_inr": 65,
        "swiggy_avg_cost_inr": 220,
        "ingredients": [
            _qty("basmati rice", "1 cup soaked 15 min"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("bay leaf", "1 leaf"),
            _qty("cinnamon", "1 small stick"),
            _qty("cardamom", "2 pods"),
            _qty("onion", "1 medium sliced"),
            _qty("carrot", "1 medium diced"),
            _qty("green peas", "1/2 cup"),
            _qty("potato", "1 small diced"),
            _qty("garam masala", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("water", "2 cups"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil and bloom cumin, bay leaf, cinnamon, and cardamom.", 60),
            _step(2, "Saute sliced onions until soft and lightly golden.", 180),
            _step(3, "Add carrot, peas, potato, and garam masala; toss briskly.", 180),
            _step(4, "Fold in drained basmati rice, water, and salt; bring to a boil.", 120),
            _step(5, "Cover on lowest heat until rice is tender, rest, and garnish with coriander.", 660),
        ],
    },
    {
        "title": "Cucumber Raita",
        "cuisine": "Pan-Indian",
        "prep_time_min": 8,
        "cook_time_min": 0,
        "servings": 3,
        "est_cost_inr": 30,
        "swiggy_avg_cost_inr": 110,
        "ingredients": [
            _qty("yogurt", "1.5 cups chilled"),
            _qty("cucumber", "1 medium grated & squeezed"),
            _qty("cumin powder", "1/2 tsp"),
            _qty("black pepper", "1/4 tsp"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "1 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Whisk chilled yogurt in a bowl until completely smooth.", 60),
            _step(2, "Fold in grated cucumber, roasted cumin powder, black pepper, and salt.", 60),
            _step(3, "Garnish with coriander leaves and serve chilled.", 30),
        ],
    },
    {
        "title": "Tomato Rasam",
        "cuisine": "South Indian",
        "prep_time_min": 10,
        "cook_time_min": 15,
        "servings": 3,
        "est_cost_inr": 30,
        "swiggy_avg_cost_inr": 150,
        "ingredients": [
            _qty("tomato", "3 ripe chopped"),
            _qty("tamarind", "1 small lime-sized ball soaked"),
            _qty("water", "2.5 cups"),
            _qty("black pepper", "1 tsp crushed"),
            _qty("cumin seeds", "1 tsp crushed"),
            _qty("turmeric powder", "1/4 tsp"),
            _qty("asafoetida", "1 pinch"),
            _qty("mustard seeds", "1/2 tsp"),
            _qty("curry leaves", "8 leaves"),
            _qty("vegetable oil", "1 tsp"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Extract thin tamarind water and crush tomatoes directly into it.", 120),
            _step(2, "Stir in turmeric, asafoetida, salt, crushed pepper, and cumin; simmer.", 480),
            _step(3, "When frothy around edges, turn off heat so aroma stays bright.", 60),
            _step(4, "Temper mustard seeds and curry leaves in oil and pour into rasam.", 45),
            _step(5, "Top with fresh coriander leaves and serve hot.", 15),
        ],
    },
    {
        "title": "South Indian Lemon Rice",
        "cuisine": "South Indian",
        "prep_time_min": 10,
        "cook_time_min": 10,
        "servings": 3,
        "est_cost_inr": 40,
        "swiggy_avg_cost_inr": 170,
        "ingredients": [
            _qty("basmati rice", "2 cups cooked & cooled"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("mustard seeds", "1 tsp"),
            _qty("peanuts", "3 tbsp raw"),
            _qty("curry leaves", "10 leaves"),
            _qty("green chili", "2 slit"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("asafoetida", "1 pinch"),
            _qty("lemon", "1 large juiced"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat oil, pop mustard seeds, and roast peanuts until crisp and golden.", 180),
            _step(2, "Add curry leaves, slit green chilies, asafoetida, and turmeric powder.", 45),
            _step(3, "Add cooled rice and salt; toss gently on low heat until golden.", 150),
            _step(4, "Switch off heat, drizzle lemon juice evenly, and finish with coriander.", 45),
        ],
    },
    {
        "title": "Aloo Paratha",
        "cuisine": "Punjabi",
        "prep_time_min": 20,
        "cook_time_min": 18,
        "servings": 3,
        "est_cost_inr": 50,
        "swiggy_avg_cost_inr": 180,
        "ingredients": [
            _qty("whole wheat flour", "1.5 cups"),
            _qty("water", "3/4 cup"),
            _qty("potato", "3 medium boiled & mashed"),
            _qty("green chili", "2 finely chopped"),
            _qty("coriander leaves", "2 tbsp chopped"),
            _qty("cumin powder", "1/2 tsp"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("garam masala", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("ghee", "2 tbsp"),
        ],
        "steps": [
            _step(1, "Knead whole wheat flour, salt, and water into a soft dough; rest covered.", 600),
            _step(2, "Mix mashed potato with chilies, coriander, cumin, chili powder, garam masala, and salt.", 120),
            _step(3, "Stuff spiced potato into dough balls, seal, and roll gently into discs.", 240),
            _step(4, "Cook each paratha on a hot tawa, brushing ghee until crisp golden spots appear.", 360),
        ],
    },
    {
        "title": "Jain Paneer Bhurji",
        "cuisine": "North Indian",
        "prep_time_min": 8,
        "cook_time_min": 12,
        "servings": 2,
        "est_cost_inr": 110,
        "swiggy_avg_cost_inr": 260,
        "ingredients": [
            _qty("paneer", "200 g crumbled"),
            _qty("ghee", "1 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("asafoetida", "1 pinch"),
            _qty("tomato", "2 medium finely chopped"),
            _qty("bell pepper", "1/2 medium finely chopped"),
            _qty("green chili", "1 chopped"),
            _qty("turmeric powder", "1/4 tsp"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("garam masala", "1/4 tsp"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Heat ghee in a pan; crackle cumin seeds and add asafoetida.", 45),
            _step(2, "Saute bell pepper and green chili for crisp texture.", 120),
            _step(3, "Add tomatoes, turmeric, red chili powder, and salt; cook until soft.", 210),
            _step(4, "Fold in crumbled paneer and cook gently without drying it out.", 150),
            _step(5, "Finish with garam masala and fresh coriander.", 30),
        ],
    },
    {
        "title": "Soya Bhurji",
        "cuisine": "North Indian",
        "prep_time_min": 15,
        "cook_time_min": 15,
        "servings": 3,
        "est_cost_inr": 50,
        "swiggy_avg_cost_inr": 210,
        "ingredients": [
            _qty("soy chunks", "1 cup"),
            _qty("water", "2 cups"),
            _qty("vegetable oil", "1.5 tbsp"),
            _qty("cumin seeds", "1 tsp"),
            _qty("onion", "1 medium finely chopped"),
            _qty("tomato", "2 medium chopped"),
            _qty("green peas", "1/4 cup"),
            _qty("ginger", "1/2 inch grated"),
            _qty("garlic", "3 cloves minced"),
            _qty("turmeric powder", "1/2 tsp"),
            _qty("coriander powder", "1 tsp"),
            _qty("red chili powder", "1/2 tsp"),
            _qty("garam masala", "1/2 tsp"),
            _qty("salt", "to taste"),
            _qty("coriander leaves", "2 tbsp chopped"),
        ],
        "steps": [
            _step(1, "Soak soy chunks in hot salted water, squeeze dry, and pulse into coarse granules.", 480),
            _step(2, "Heat oil, crackle cumin seeds, and saute onion, ginger, and garlic.", 240),
            _step(3, "Add tomatoes, peas, and dry spices; cook until masala thickens.", 240),
            _step(4, "Stir in minced soy granules and roast on medium heat until flavorful.", 300),
            _step(5, "Finish with garam masala and coriander leaves.", 45),
        ],
    },
]


def _build_and_validate_records() -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Validate ingredient references, slug uniqueness, and deterministic safety rollups."""
    ing_by_name: dict[str, dict[str, Any]] = {}
    for item in NORMALIZED_INGREDIENTS:
        key = item["canonical_name"].strip().lower()
        if key in ing_by_name:
            raise ValueError(f"Duplicate ingredient canonical_name: {key}")
        ing_by_name[key] = item

    seen_slugs: set[str] = set()
    prepared_recipes: list[dict[str, Any]] = []

    for recipe in CURATED_RECIPES:
        slug = make_token_sorted_slug(recipe["title"])
        if not slug:
            raise ValueError(f"Empty slug generated for title: {recipe['title']}")
        if slug in seen_slugs:
            raise ValueError(f"Duplicate token-sorted slug '{slug}' for '{recipe['title']}'")
        seen_slugs.add(slug)

        linked_ings: list[dict[str, Any]] = []
        ingredients_json: list[dict[str, Any]] = []
        for entry in recipe["ingredients"]:
            ing_key = entry["name"].strip().lower()
            if ing_key not in ing_by_name:
                raise ValueError(
                    f"Recipe '{recipe['title']}' references unknown ingredient '{entry['name']}'"
                )
            ing_row = ing_by_name[ing_key]
            linked_ings.append(ing_row)
            ingredients_json.append(
                {
                    "name": ing_row["canonical_name"],
                    "quantity": entry["quantity"],
                    "is_pantry_basic": ing_row["is_pantry_basic"],
                }
            )

        diet_tags, allergens = compute_recipe_safety_metadata(linked_ings)
        prepared_recipes.append(
            {
                "title": recipe["title"],
                "slug": slug,
                "cuisine": recipe["cuisine"],
                "prep_time_min": recipe["prep_time_min"],
                "cook_time_min": recipe["cook_time_min"],
                "servings": recipe["servings"],
                "est_cost_inr": recipe["est_cost_inr"],
                "swiggy_avg_cost_inr": recipe["swiggy_avg_cost_inr"],
                "ingredient_names": [row["canonical_name"] for row in linked_ings],
                "ingredients_json": ingredients_json,
                "steps_json": recipe["steps"],
                "diet_tags": diet_tags,
                "allergens": allergens,
                "is_verified": True,
                "source_url": None,
            }
        )

    return NORMALIZED_INGREDIENTS, prepared_recipes


def seed(dry_run: bool = False) -> None:
    ingredients, recipes = _build_and_validate_records()

    if dry_run:
        print(f"DRY RUN OK: {len(ingredients)} normalized ingredients, {len(recipes)} recipes validated.")
        for r in recipes:
            print(
                f"  - {r['title']} [{r['slug']}] | "
                f"diet={r['diet_tags']} | allergens={r['allergens']} | steps={len(r['steps_json'])}"
            )
        return

    client = get_supabase_client()

    # 1. Upsert normalized ingredients and map canonical_name -> id
    client.table("normalized_ingredients").upsert(
        ingredients, on_conflict="canonical_name"
    ).execute()

    res = client.table("normalized_ingredients").select("id, canonical_name").execute()
    id_map = {row["canonical_name"]: row["id"] for row in (res.data or [])}

    # 2. Build recipe payloads with resolved ingredient_ids and upsert by slug
    payloads: list[dict[str, Any]] = []
    for recipe in recipes:
        ingredient_ids = sorted({id_map[name] for name in recipe["ingredient_names"]})
        payload = {
            k: v for k, v in recipe.items() if k != "ingredient_names"
        }
        payload["ingredient_ids"] = ingredient_ids
        payloads.append(payload)

    client.table("recipes").upsert(payloads, on_conflict="slug").execute()
    print(f"SEED COMPLETE: {len(ingredients)} ingredients, {len(payloads)} verified recipes upserted.")


def main() -> None:
    parser = argparse.ArgumentParser(description="Seed AaharSaathi Supabase catalog.")
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Validate all ingredients, slugs, and safety rollups without connecting to Supabase.",
    )
    args = parser.parse_args()
    seed(dry_run=args.dry_run)


if __name__ == "__main__":
    main()
