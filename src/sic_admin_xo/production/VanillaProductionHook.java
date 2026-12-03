package sic_admin_xo.production;

import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.econ.MonthlyReport;
import com.fs.starfarer.api.campaign.listeners.CustomProductionListener;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.impl.campaign.intel.misc.ProductionReportIntel;

/**
 * Vanilla custom production. CoreScript.doCustomProduction() moves the finished ships into the
 * gathering point's storage, then builds a ProductionReportIntel around the same ProductionData
 * and fires CustomProductionListener (new in 0.98.5) before posting it. The FleetMemberAPI
 * instances in that data are the ones now sitting in storage, so stamping them here changes the
 * delivered ships. It fires once per report, at the moment production is delivered.
 */
public class VanillaProductionHook implements CustomProductionListener {

    public static final String CUSTOM_PRODUCTION_CARGO = "Heavy Industry - Custom Production";

    @Override
    public void reportCustomProductionGenerated(MonthlyReport report, ProductionReportIntel intel) {
        if (intel == null || !ProducedShipStamper.isActive()) return;

        ProductionReportIntel.ProductionData data = intel.getData();
        if (data == null) return;

        // Not getCargo(), which would add an empty entry to reports that never had one.
        CargoAPI cargo = data.data.get(CUSTOM_PRODUCTION_CARGO);
        if (cargo == null || cargo.getMothballedShips() == null) return;

        for (FleetMemberAPI member : cargo.getMothballedShips().getMembersListCopy()) {
            ProducedShipStamper.stamp(member);
        }
    }
}
