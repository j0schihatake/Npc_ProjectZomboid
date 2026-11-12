-- PersonalKnox mod registries: engine B42 loads this via ModRegistries.init()
-- before mod scripts, so character_trait_definition blocks can resolve their type.
-- ResourceLocation lowercases ids, so legacy save ids "PersonalKnox:CompanionsN"
-- resolve to the same "personalknox:companionsn" entries.
CharacterTrait.register("personalknox:companions1")
CharacterTrait.register("personalknox:companions2")
CharacterTrait.register("personalknox:companions3")
CharacterTrait.register("personalknox:companions4")

-- Compatibility-only ids for a save created with Knox Event Expanded.  The
-- minimal PersonalKnox dev profile intentionally does not load KEE, but B42
-- dereferences every saved CharacterTrait while loading PlayerDB.  Registering
-- these inert ids preserves the player record without importing KEE scripts,
-- UI, traits effects or a dependency on that mod.
CharacterTrait.register("kee:companions_1")
CharacterTrait.register("kee:companions_2")
CharacterTrait.register("kee:companions_3")
CharacterTrait.register("kee:companions_4")
CharacterTrait.register("kee:nosy_neighbor")
CharacterTrait.register("kee:town_local")
