package com.thelab.food

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.AppShortcut
import com.thelab.core.FOOD_ON
import com.thelab.core.FeatureVisibility
import com.thelab.core.LabFeature
import com.thelab.core.LabTool
import com.thelab.core.Navigator
import com.thelab.core.data.LOW_DAYS
import com.thelab.core.data.Reader
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.WeekReview
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabIcons
import com.thelab.food.custom.RECIPE_ONCE_PART
import com.thelab.food.label.LabelReading
import com.thelab.food.log.AddFoodScreen
import com.thelab.food.log.ChangeEntryScreen
import com.thelab.food.log.EMPTY_HOURS_PART
import com.thelab.food.log.FoodHomeScreen
import com.thelab.food.log.LogFoodScreen
import com.thelab.food.log.NumbersScreen
import com.thelab.food.photo.PHOTO_PART
import com.thelab.food.photo.PhotoMeal
import com.thelab.food.photo.PhotoMealScreen
import com.thelab.food.photo.TYPE_PART
import com.thelab.food.photo.TypeMeal
import com.thelab.food.photo.TypeMealScreen
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.WeekPlanScreen
import com.thelab.food.restaurants.ORDER_PART
import com.thelab.food.restaurants.Restaurants
import com.thelab.food.restaurants.WhatToOrder
import com.thelab.food.restaurants.orderScreens
import com.thelab.food.restaurants.restaurantScreens
import com.thelab.food.targets.BIG_DAY_PART
import com.thelab.food.targets.DAY_TARGETS_PART
import com.thelab.food.targets.PlanBigDay
import com.thelab.food.targets.SEASON_PART
import com.thelab.food.targets.SeasonHome
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsHome
import com.thelab.food.targets.WHAT_IF_PART
import com.thelab.food.targets.WhatIf
import com.thelab.food.targets.targetScreens
import com.thelab.food.today.ADD_FOOD_LINK
import com.thelab.food.today.FILL_PART
import com.thelab.food.today.FINISH_PART
import com.thelab.food.today.FOOD_LINK
import com.thelab.food.today.FinishDayScreen
import com.thelab.food.today.FOOD_TODAY_CARDS
import com.thelab.food.today.foodNextSteps
import com.thelab.food.today.foodWeekTips
import com.thelab.food.usual.USUAL_MEALS
import com.thelab.food.water.WATER_PART
import com.thelab.food.water.Water
import com.thelab.food.water.waterScreens
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime

object FoodFeature : LabFeature {
    override val id = "food"
    override val home = FoodHome
    override val label = "Food"
    override val icon = R.drawable.ic_food
    override val hue = LabHue.GREEN
    override val parts = listOf(BarcodeScan, PHOTO_PART, TYPE_PART, LabelReading, Restaurants, ORDER_PART, RECIPE_ONCE_PART, TARGETS_PART, DAY_TARGETS_PART, BIG_DAY_PART, SEASON_PART, WHAT_IF_PART, FILL_PART, FINISH_PART, PLAN_PART, EMPTY_HOURS_PART, WATER_PART)
    override val automations = listOf(WEEKLY_TARGETS, LOW_DAYS, USUAL_MEALS)
    override val tools = listOf(
        LabTool("Add food", LabIcons.search) { AddFood.now() },
        LabTool("Scan", LabIcons.scan, BarcodeScan) { ScanBarcode.now() },
        LabTool("Photo", LabIcons.camera, PHOTO_PART) { PhotoMeal() },
        LabTool("Type it", LabIcons.note, TYPE_PART) { TypeMeal() },
        LabTool("What to order", LabIcons.question, ORDER_PART) { WhatToOrder() },
        LabTool("Finish my day", LabIcons.dinner, FINISH_PART, TARGETS_PART) { FinishDay.now() },
        LabTool("Water", LabIcons.water, WATER_PART) { Water() },
        LabTool("My foods", LabIcons.bookmark) { MyFoods() },
        LabTool("Week plan", LabIcons.plan, PLAN_PART) { WeekPlan },
        LabTool("Targets", LabIcons.target, TARGETS_PART) { TargetsHome },
        LabTool("Bulk and cut plan", LabIcons.season, SEASON_PART, TARGETS_PART) { SeasonHome },
        LabTool("What if I ate more?", LabIcons.trend, WHAT_IF_PART, TARGETS_PART) { WhatIf },
        LabTool("Big day", LabIcons.savings, BIG_DAY_PART, TARGETS_PART) { PlanBigDay() },
    )
    override val shortcuts = listOf(AppShortcut("food.scan", "Scan food", R.drawable.ic_scan, SCAN_LINK, BarcodeScan))

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<FoodHome> { FoodHomeScreen(navigator) }
        entry<FoodOn> { FoodHomeScreen(navigator, it.day, navigator::back) }
        entry<WeekPlan> { WeekPlanScreen(navigator) }
        entry<AddFood> { AddFoodScreen(it.slot, navigator) }
        entry<LogFood> { LogFoodScreen(it, navigator) }
        entry<ChangeEntry> { ChangeEntryScreen(it, navigator) }
        entry<QuickAdd> { NumbersScreen(record = null, it.slot, navigator, it) }
        entry<PhotoMeal> { PhotoMealScreen(it, navigator) }
        entry<TypeMeal> { TypeMealScreen(it, navigator) }
        entry<FinishDay> { FinishDayScreen(it, navigator) }
        myFoodsScreens(navigator)
        scanScreens(navigator)
        restaurantScreens(navigator)
        orderScreens(navigator)
        targetScreens(navigator)
        waterScreens(navigator)
    }

    override fun screenAt(link: String): NavKey? = when {
        link == FOOD_LINK -> FoodHome
        link == ADD_FOOD_LINK -> AddFood.now()
        link == SCAN_LINK -> ScanBarcode.now()
        link.startsWith(FOOD_ON) -> FoodOn(LocalDate.parse(link.removePrefix(FOOD_ON)))
        else -> null
    }

    override val todayCards = FOOD_TODAY_CARDS

    @Composable
    override fun nextSteps(navigator: Navigator, now: ZonedDateTime) = foodNextSteps(now)

    override fun Reader.weekTips(week: WeekReview, now: OffsetDateTime, context: Context, visibility: FeatureVisibility) = foodWeekTips(week, now.toLocalDate(), visibility)
}
