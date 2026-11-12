-- PersonalKnox mod registries: engine B42 loads this via ModRegistries.init()
-- before mod scripts, so character_trait_definition blocks can resolve their type.
-- ResourceLocation lowercases ids, so legacy save ids "PersonalKnox:CompanionsN"
-- resolve to the same "personalknox:companionsn" entries.
CharacterTrait.register("personalknox:companions1")
CharacterTrait.register("personalknox:companions2")
CharacterTrait.register("personalknox:companions3")
CharacterTrait.register("personalknox:companions4")
