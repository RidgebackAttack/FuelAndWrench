package de.spritbuch.app

/** Texte des Imports in der Sprache der App. */
object ImportText : ImportTexts {
    override val date get() = str(R.string.col_date)
    override val odometer get() = str(R.string.odometer)
    override val amount get() = str(R.string.amount)
    override val empty get() = str(R.string.import_empty)
    override val noEntries get() = str(R.string.import_no_entries)
    override val needDateTitle get() = str(R.string.import_need_date_title)
    override val needDateAmount get() = str(R.string.import_need_date_amount)
    override fun original(amount: Double, currency: String) = str(R.string.original_amount, amount.fmt(2) + " " + currency)
    override fun repeat(x: String) = str(R.string.import_repeat_note, x)
    override fun category(key: String) = lbl(key)
    override fun distance(x: Int, unit: String) = x.dist(unit)
}

val CodeField.label: String
    get() = str(
        when (this) {
            CodeField.FUEL -> R.string.fuel_type
            CodeField.TIRES -> R.string.tires
            CodeField.STYLE -> R.string.driving_style
            CodeField.ROUTE -> R.string.route
        },
    )
